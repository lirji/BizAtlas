"""Run the team role browser flow on two temporary schemas and a loopback Keycloak."""
from pathlib import Path
from urllib.request import Request, urlopen
from urllib.parse import urlencode
import argparse
import copy
import re
import shutil
import time
import tempfile
from urllib.error import HTTPError
from uuid import uuid4
import json
import os
import runpy
import socket
import subprocess

ROOT = Path(__file__).resolve().parents[2]

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--runtime-root", type=Path, default=ROOT, help="Checkout containing built V2 service packages")
parser.add_argument("--keycloak-home", type=Path, required=True, help="Existing extracted Keycloak runtime")
parser.add_argument("--realm-template", type=Path, required=True, help="Existing test realm template with catalog-only client")
parser.add_argument("--frontend-dist", type=Path, required=True, help="Frontend built with V2 account and governance enabled")
parser.add_argument("--source-schema", default="bizatlas_v2_full_delivery_source_r81", help="Isolated restored R81 schema")
parser.add_argument("--output", type=Path, required=True, help="Existing directory for new acceptance evidence")
args = parser.parse_args()
runtime = args.runtime_root.resolve()
frontend_dist = args.frontend_dist.resolve()
modules = {
    "knowledge-authority": "knowledge-authority",
    "production-service": "production-service",
    "gateway": "bizatlas-gateway",
}
jars = {
    module: runtime / f"v2/{module}/target/{artifact}-2.0.0-SNAPSHOT.jar"
    for module, artifact in modules.items()
}
if not re.fullmatch(r"bizatlas_v2_[a-z0-9_]{1,52}", args.source_schema):
    parser.error("source schema must be an isolated bizatlas_v2_ schema")
if not (args.keycloak_home / "bin/kc.sh").is_file() or not args.realm_template.is_file():
    parser.error("Keycloak runtime or realm template is missing")
if not (frontend_dist / "index.html").is_file() or not (ROOT / "frontend/node_modules/.bin/vite").exists():
    parser.error("frontend artifact or installed Vite is missing")
if not any("打开工作台" in asset.read_text(encoding="utf-8") for asset in (frontend_dist / "assets").glob("v2-account-*.js")):
    parser.error("frontend bundle must enable both V2 account and governance")
if not all(jar.is_file() for jar in jars.values()):
    parser.error("Authority, Production and Gateway packages are required in --runtime-root")
container = "bizatlas-acceptance-mysql-1"
project = subprocess.check_output(
    ["docker", "inspect", "--format", '{{index .Config.Labels "com.docker.compose.project"}}', container],
    text=True, timeout=15,
).strip()
port_binding = subprocess.check_output(["docker", "port", container, "3306/tcp"], text=True, timeout=15).strip()
if project != "bizatlas-acceptance" or port_binding != "127.0.0.1:33312":
    parser.error("the acceptance MySQL must be bound to 127.0.0.1:33312 under the bizatlas-acceptance project")
os.umask(0o077)
tag = uuid4().hex[:8]
evidence = args.output.resolve() / ("team-browser-" + tag)
evidence.mkdir()
print("证据目录", evidence, flush=True)
source = args.source_schema
authority_db = 'bizatlas_v2_governance_sandbox_role_' + tag
production_db = 'bizatlas_v2_production_write_role_' + tag
username, password = 'bav2_role_' + tag, uuid4().hex
cli = ['docker','exec','-i',container,'sh','-c',
       'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -sNr --default-character-set=utf8mb4']
helpers = runpy.run_path(str(ROOT / 'v2/scripts/smoke-foundation.py'))
workers = []

def db(query):
    return subprocess.check_output(cli, input=query, text=True, timeout=60).strip()

def port():
    with socket.socket() as server:
        server.bind(('127.0.0.1', 0))
        return server.getsockname()[1]

def request(origin, path, bearer, status, label, method='GET', body=None, key=None):
    headers = {'Authorization': 'Bearer ' + bearer}
    if body is not None:
        headers.update({'Content-Type': 'application/json', 'Idempotency-Key': key or str(uuid4())})
    try:
        response = urlopen(Request(origin + path, method=method, headers=headers,
                                   data=None if body is None else json.dumps(body).encode()), timeout=15)
    except HTTPError as failure:
        response = failure
    with response:
        data = response.read()
        assert response.status == status, (label, response.status, status, data[:250])
        print('PASS', label, status, flush=True)
        return json.loads(data) if status == 200 else None

def launch(module, prefix, jdbc, port_number, issuer, extra=None):
    environment = os.environ | {
        'JAVA_TOOL_OPTIONS':'-Xmx224m -XX:ActiveProcessorCount=1',
        'BIZATLAS_V2_ISSUER':issuer,
        f'BIZATLAS_V2_{prefix}_DB_USER':username,
        f'BIZATLAS_V2_{prefix}_DB_PASSWORD':password,
        f'BIZATLAS_V2_{prefix}_JDBC_URL':f'jdbc:mysql://127.0.0.1:33312/{jdbc}?connectionTimeZone=UTC',
        f'BIZATLAS_V2_{prefix}_PORT':str(port_number),
    } | (extra or {})
    with (evidence/(module+'.log')).open('wb') as log:
        worker = subprocess.Popen(['java','-jar',str(jars[module])],
                                  env=environment, stdout=log, stderr=subprocess.STDOUT)
    workers.append(worker)
    helpers['wait_ready'](worker, port_number)
    return f'http://127.0.0.1:{port_number}'

idp_port = port()
idp_origin = f'http://127.0.0.1:{idp_port}'
realm_name = 'bizatlas-v2-acceptance-' + tag
issuer_url = idp_origin + '/realms/' + realm_name
identities = {
    'fixture-manager':'identity.organization.manage identity.workspace.manage knowledge.membership.read',
    'fixture-owner':'production.draft.read production.draft.write knowledge.membership.read knowledge.review.read knowledge.review.submit',
    'fixture-author':'production.draft.read production.draft.write knowledge.review.read knowledge.review.submit knowledge.membership.read',
    'fixture-reviewer':'knowledge.review.read knowledge.review.decide knowledge.membership.read',
    'fixture-publisher':'knowledge.review.read knowledge.review.release knowledge.review.withdraw knowledge.membership.read',
    'fixture-reader':'knowledge.membership.read knowledge.review.read production.draft.read',
    'fixture-other':'knowledge.review.read knowledge.review.decide knowledge.membership.read',
}
subjects = {login: str(uuid4()) for login in identities}
passwords = {login: uuid4().hex for login in identities}
tokens = {}
client_secret = uuid4().hex
realm = json.loads(args.realm_template.read_text())
realm['realm'] = realm_name
realm['roles'] = {'realm':[{'name': login} for login in identities]}
scope_names = sorted({scope for value in identities.values() for scope in value.split()})
known = {scope['name'] for scope in realm['clientScopes']}
realm['clientScopes'] += [{'name':scope,'protocol':'openid-connect','attributes':{'include.in.token.scope':'true'}}
                         for scope in scope_names if scope not in known]
realm['scopeMappings'] = [{'clientScope':scope,'roles':[login for login, scopes in identities.items() if scope in scopes.split()]}
                          for scope in scope_names]
realm['users'] = [{'id':subjects[login],'username':login,'enabled':True,'emailVerified':True,
                   'firstName':'Fixture','lastName':login,'email':login+'@isolated.example','realmRoles':[login],
                   'credentials':[{'type':'password','value':passwords[login],'temporary':False}]} for login in identities]
client = copy.deepcopy(next(item for item in realm['clients'] if item['clientId']=='catalog-only'))
client.update(clientId='bizatlas-acceptance-probe', publicClient=False, secret=client_secret,
              standardFlowEnabled=False, directAccessGrantsEnabled=True, fullScopeAllowed=False,
              optionalClientScopes=scope_names, redirectUris=[], webOrigins=[])
gateway_port, web_port = port(), port()
web_url=f'http://127.0.0.1:{web_port}'
web_secret=uuid4().hex
web=copy.deepcopy(client)
web.update(clientId='bizatlas-browser-roles',secret=web_secret,standardFlowEnabled=True,directAccessGrantsEnabled=False,
           redirectUris=[web_url+'/login/oauth2/code/bizatlas-v2-web'],webOrigins=[web_url])
web.pop('id',None)
browser_scopes=('catalog.read','knowledge.membership.read','identity.workspace.manage','identity.organization.manage')
for item in browser_scopes:
    if item not in {entry['name'] for entry in realm['clientScopes']}:
        realm['clientScopes'].append({'name':item,'protocol':'openid-connect','attributes':{'include.in.token.scope':'true'}})
realm['scopeMappings'].append({'clientScope':'catalog.read','roles':list(identities)})
web['optionalClientScopes'] = sorted(set(scope_names)|set(browser_scopes))
realm['clients'] = [client,web]
def login(login):
    request = Request(issuer_url+'/protocol/openid-connect/token', data=urlencode({
        'grant_type':'password','client_id':client['clientId'],'client_secret':client_secret,
        'username':login,'password':passwords[login],'scope':'openid '+identities[login],
    }).encode())
    with urlopen(request, timeout=10) as response:
        payload=json.load(response)
    assert set(identities[login].split()) <= set(payload['scope'].split()), (login, payload['scope'])
    print('PASS isolated OIDC login',login,flush=True)
    return payload['access_token']

# 证据目录仅保留日志和截图，临时身份服务在进程停止后整体回收。
scratch = tempfile.TemporaryDirectory(prefix="bizatlas-team-")
keycloak_home = Path(scratch.name) / "keycloak"
created = False
try:
    shutil.copytree(args.keycloak_home, keycloak_home,
                    ignore=shutil.ignore_patterns('data','logs'))
    realm_file = keycloak_home/'data/import'/f'{realm_name}-realm.json'
    realm_file.parent.mkdir(parents=True)
    realm_file.write_text(json.dumps(realm))
    with (evidence/'keycloak.log').open('wb') as log:
        idp = subprocess.Popen([str(keycloak_home/'bin/kc.sh'),'start-dev','--http-host=127.0.0.1',
            f'--http-port={idp_port}', '--hostname='+idp_origin, '--import-realm','--db=dev-file'],
            env=os.environ|{'JAVA_OPTS_KC_HEAP':'-Xms160m -Xmx384m','JAVA_OPTS_APPEND':'-XX:ActiveProcessorCount=1',
                            'JAVA_HOME':subprocess.check_output(['/usr/libexec/java_home','-v','21'],text=True).strip()},
            stdout=log,stderr=subprocess.STDOUT)
    workers.append(idp)
    deadline=time.monotonic()+90
    while time.monotonic()<deadline and idp.poll() is None:
        try:
            with urlopen(issuer_url+'/.well-known/openid-configuration', timeout=2) as response:
                if response.status==200:
                    break
        except OSError:
            time.sleep(.4)
    else:
        raise TimeoutError('isolated Keycloak unavailable')
    tokens.update({name:login(name) for name in identities})
    realm_file.unlink()
    common = ['account','workspace','workspace_grant','policy_clock','audit_event','taxonomy_version','taxonomy_term','release_manifest','release_head','release_collection','collection_version']
    creation = []
    for schema, tables in ((authority_db,common+['editor_review','knowledge_draft','draft_illustration','release_card','release_relation','knowledge_version','knowledge_item','version_facet','search_document','governance_record','knowledge_claim']), (production_db,common+['content_task','knowledge_draft','knowledge_version','knowledge_item','draft_illustration'])):
        creation += [f'CREATE DATABASE {schema} CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs;', f'USE {schema};']
        creation.extend(f'CREATE TABLE {table} LIKE {source}.{table};' for table in tables)
        creation += [(ROOT / 'v2/knowledge-authority/migrations/V001__external_identity.sql').read_text(),
          f"""INSERT INTO workspace(workspace_key,space_type,name)
                VALUES ('reference','REFERENCE','隔离参考空间'),('isolated-team','TEAM','隔离团队');
              INSERT INTO account(login_key,person_key) VALUES ('fixture-manager','person-manager');
              INSERT INTO external_identity_binding(issuer,subject,account_id)
                  SELECT {('0x'+issuer_url.encode().hex())},'{subjects['fixture-manager']}',id FROM account;
              INSERT INTO policy_clock(id,epoch) VALUES (1,100);
              INSERT INTO workspace_grant (workspace_id,account_id,role_code,domain_code)
                  SELECT w.id,a.id,'ADMIN','*' FROM workspace w CROSS JOIN account a WHERE a.login_key='fixture-manager';"""]
    for fixture_schema in (authority_db,production_db):
        creation += [f"USE {fixture_schema};", f"""
            INSERT INTO taxonomy_version SELECT * FROM {source}.taxonomy_version ORDER BY id LIMIT 1;
            SET @taxonomy=(SELECT id FROM taxonomy_version LIMIT 1);
            SET @space=(SELECT id FROM workspace WHERE workspace_key='isolated-team');
            SET @manager=(SELECT id FROM account WHERE login_key='fixture-manager');
            INSERT INTO taxonomy_term(taxonomy_id,dimension,term_code,label,definition) VALUES
                (@taxonomy,'domain','alpha','业务领域甲','隔离验收'),
                (@taxonomy,'domain','beta','业务领域乙','隔离验收');
            INSERT INTO release_manifest(workspace_id,channel,sequence_no,taxonomy_id,author_id)
                VALUES (@space,'EXPLORE',81,@taxonomy,@manager);
            SET @manifest=LAST_INSERT_ID();
            INSERT INTO release_head(workspace_id,channel,manifest_id) VALUES (@space,'EXPLORE',@manifest);
            INSERT INTO collection_version(workspace_id,collection_key,version_no,taxonomy_id,kind,title,payload,state)
                VALUES (@space,'catalog.team-fixture',1,@taxonomy,'CATALOG','隔离工作台目录',
                  JSON_OBJECT('topics',JSON_OBJECT('fixture',JSON_OBJECT('title','演练专题','domains',JSON_OBJECT(
                      'alpha',JSON_OBJECT('title','业务领域甲'),'beta',JSON_OBJECT('title','业务领域乙')),
                      'moduleGroups',JSON_ARRAY(JSON_OBJECT('modules',JSON_ARRAY(
                          JSON_OBJECT('key','module.fixture.alpha','title','团队交付模块','refs',JSON_ARRAY()))))))),'PUBLISHED');
            INSERT INTO release_collection(manifest_id,collection_id) VALUES (@manifest,LAST_INSERT_ID());
            """]
    creation.append(f'USE {authority_db};')
    creation.extend(path.read_text() for path in sorted((ROOT / 'v2/knowledge-authority/migrations').glob('V00[2-8]__*.sql')))
    creation.append(f'USE {production_db};')
    creation.append((ROOT / 'v2/production-service/migrations/V001__draft_media_replacement.sql').read_text())
    creation.append((ROOT / 'v2/production-service/migrations/V002__authority_draft_base.sql').read_text())
    db('\n'.join(creation))
    db(f"CREATE USER '{username}'@'%' IDENTIFIED BY '{password}';"
       + ''.join(f"GRANT SELECT,INSERT,UPDATE,DELETE ON {schema}.* TO '{username}'@'%';"
                 for schema in (authority_db,production_db)))
    created = True
    prod_port=port()
    authority = launch('knowledge-authority','AUTHORITY',authority_db,port(),issuer_url,
                       {'BIZATLAS_V2_AUTHORITY_GOVERNANCE_ENABLED':'true', 'BIZATLAS_V2_AUTHORITY_REVIEW_INTAKE_ENABLED':'true', 'BIZATLAS_V2_REVIEW_PRODUCTION_ORIGIN':f'http://127.0.0.1:{prod_port}'})
    production = launch('production-service','PRODUCTION',production_db,prod_port,issuer_url,
                       {'BIZATLAS_V2_PRODUCTION_DRAFT_WRITE_ENABLED':'true','BIZATLAS_V2_AUTHORITY_ORIGIN':authority})
    manager = tokens['fixture-manager']
    members = '/api/v2/account/teams/isolated-team/members'
    for role, subject in subjects.items():
        if role != 'fixture-manager':
            request(authority, members, manager, 200, 'register '+role, 'PUT',
                    {'login':role,'person':role+'-person','subject':subject})
    # Production's separate local identity projection must contain the provisioned stable identities.
    db(f"""INSERT INTO {production_db}.account
        SELECT * FROM {authority_db}.account WHERE login_key<>'fixture-manager';
        INSERT INTO {production_db}.external_identity_binding(issuer,subject,account_id)
        SELECT issuer,subject,account_id FROM {authority_db}.external_identity_binding
        WHERE account_id NOT IN (SELECT id FROM {authority_db}.account WHERE login_key='fixture-manager');""")
    browser_env=os.environ | {'JAVA_TOOL_OPTIONS':'-Xmx224m -XX:ActiveProcessorCount=1',
        'BIZATLAS_V2_ISSUER':issuer_url,'SPRING_PROFILES_ACTIVE':'local-static,browser-preview',
        'BIZATLAS_V2_GATEWAY_PORT':str(gateway_port),'BIZATLAS_V2_AUTHORITY_ORIGIN':authority,
        'BIZATLAS_V2_PRODUCTION_ORIGIN':production,'BIZATLAS_V2_WEB_ACCOUNT_ENABLED':'true','BIZATLAS_V2_WEB_GOVERNANCE_ENABLED':'true',
        'BIZATLAS_V2_WEB_WORKSPACE_READERS_ENABLED':'true','BIZATLAS_V2_WEB_ORGANIZATION_REGISTRATION_SCOPE_ENABLED':'true',
        'BIZATLAS_V2_WEB_CLIENT_ID':web['clientId'],'BIZATLAS_V2_WEB_CLIENT_SECRET':web_secret,
        'BIZATLAS_V2_WEB_CALLBACK':web['redirectUris'][0],'BIZATLAS_V2_WEB_INSECURE_LOOPBACK':'true',
        'VITE_BIZATLAS_V2_ACCOUNT':'true','VITE_BIZATLAS_V2_GOVERNANCE':'true','BIZATLAS_V2_WEB_ORIGIN':f'http://127.0.0.1:{gateway_port}'}
    with (evidence/'gateway.log').open('wb') as log:
        gateway=subprocess.Popen(['java','-jar',str(jars['gateway'])],
            env=browser_env,stdout=log,stderr=subprocess.STDOUT)
    workers.append(gateway)
    helpers['wait_ready'](gateway,gateway_port)
    with (evidence/'frontend.log').open('wb') as log:
        frontend=subprocess.Popen(['node','node_modules/vite/bin/vite.js','preview','--strictPort','--port',str(web_port),
                                   '--outDir',str(frontend_dist)],
            cwd=ROOT / 'frontend',env=browser_env,stdout=log,stderr=subprocess.STDOUT)
    workers.append(frontend)
    for retry in range(30):
        try:
            with urlopen(web_url+'/account',timeout=1) as ready:
                if ready.status==200: break
        except OSError:
            time.sleep(.4)
    else: raise TimeoutError('browser acceptance origin did not start')
    chrome_probe = ROOT / 'frontend/scripts/rehearse-v2-team-roles.mjs'
    payload={'origin':web_url,'outDir':str(evidence.resolve()),'credentials':{
        login.removeprefix('fixture-'):{'username':login,'password':passwords[login]} for login in identities}}
    subprocess.run(['node',str(chrome_probe)],input=json.dumps(payload),text=True,timeout=160,check=True)

    assert db(f'SELECT COUNT(*) FROM {authority_db}.governance_outbox;') == '0'
    assert db(f"SELECT COUNT(*) FROM {authority_db}.release_manifest m JOIN {authority_db}.workspace w "
              f"ON w.id=m.workspace_id WHERE w.workspace_key='reference';") == '0'
finally:
    for worker in reversed(workers):
        helpers['stop'](worker)
    scratch.cleanup()
    if created:
        db(f"ALTER USER '{username}'@'%' ACCOUNT LOCK;")
