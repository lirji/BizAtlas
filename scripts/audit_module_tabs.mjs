import assert from "node:assert/strict";
import { readFileSync, writeFileSync } from "node:fs";
import { chromium } from "../frontend/node_modules/playwright/index.mjs";
const report = JSON.parse(readFileSync(process.argv[2], "utf8"));
const base = process.env.BIZATLAS_BROWSER_ORIGIN ?? "http://127.0.0.1:15173";
const only = process.argv[4] ? new Set(process.argv[4].split(",")) : null;
const pass = readFileSync(".runtime/local.env", "utf8").split("\n").find(line => line.startsWith("BIZATLAS_LOCAL_PASSWORD=")).slice("BIZATLAS_LOCAL_PASSWORD=".length);
const browser = await chromium.launch();
const context = await browser.newContext({viewport:{width:1440,height:900}});
const login = await context.newPage();
await login.goto(base);
await login.getByLabel("账号",{exact:true}).fill("owner");
await login.getByLabel("密码",{exact:true}).fill(pass);
await login.getByRole("button",{name:"登录",exact:true}).click();
await login.getByRole("button",{name:"账号菜单"}).waitFor();
await login.close();
const tabs = [
  ["业务能力", [["CAPABILITY","业务能力"]]], ["业务场景",[["SCENARIO","业务场景"],["CASE","业务案例"]]],
  ["功能与设计",[["FUNCTION","系统功能清单"],["MENU","运营菜单"],["UX_PATTERN","页面设计参考"]]],
  ["流程与规则",[["FLOW","业务流程"],["RULE","业务规则"],["METRIC","数据指标"]]],
  ["研发参考",[["DOMAIN_MODEL","领域模型"],["ACCESS_PATTERN","权限参考"],["TECHNIQUE","技术参考"],["CHECK","验收参考"],["DEPENDENCIES","上下游依赖"]]],
  ["知识缺口",[]],
];
const modules = report.topics.flatMap(topic=>topic.modules.map(m=>({...m,topic:topic.key}))).filter(m=>!only||only.has(m.key));
const results = [];
const escape = text => text.replace(/[.*+?^${}()|[\]\\]/g,'\\$&');
async function scan(page,m){
  const checked=[];
  try{
    await page.goto(base+"/map/"+m.topic+"?module="+m.key+"&release="+report.release.sequence,{waitUntil:"domcontentloaded"});
    const workspace=page.locator(".system-workspace");
    await workspace.getByRole("heading",{name:m.title,exact:true,level:1}).waitFor();
    await workspace.getByRole("heading",{name:"业务全景",exact:true}).waitFor();
    checked.push("OVERVIEW");
    for(const [primary,sections] of tabs){
      await workspace.getByRole("tab",{name:primary,exact:true}).click();
      if(primary==="知识缺口") {
        await workspace.locator("#module-gaps").waitFor();
        checked.push("GAPS");
      }
      for(const [key,label] of sections){
        const expected=key==="MENU"?m.menuTemplates:key==="DEPENDENCIES"?m.dependencyEdges:m.counts[key]??0;
        const nested=["功能与设计","流程与规则","研发参考"].includes(primary);
        if(nested){
          const tab=workspace.getByRole("tab",{name:new RegExp("^"+escape(label)+"\\s*"+expected+"$")});
          await tab.click();
        }
        const id=key==="MENU"?"module-menus":key==="DEPENDENCIES"?"module-dependencies":"module-"+key;
        if(expected>0){
          await workspace.locator("#"+id).waitFor();
        } else {
          const empty=workspace.locator(".system-empty").filter({hasText:label});
          await empty.getByText(/待建设|可读|适用|待核验|未编排/).first().waitFor();
        }
        checked.push(key);
      }
    }
    return {key:m.key,checks:checked};
  } catch(err){return{key:m.key,checks:checked,error:String(err)}}
}
try{
  const workers=Array.from({length:4},async(_,offset)=>{
    const page=await context.newPage();
    page.setDefaultTimeout(10000);
    for(let index=offset;index<modules.length;index+=4){
      const result=await scan(page,modules[index]);
      results.push(result);
      if(result.error) console.log(result.key,result.checks.at(-1),result.error.slice(0,335));
    }
    await page.close();
  });
  await Promise.all(workers);
  writeFileSync(process.argv[3],JSON.stringify({release:report.release.sequence,modules:results},null,2)+"\n");
  console.log(report.release.sequence,results.length,results.reduce((a,m)=>a+m.checks.length,0),results.filter(r=>r.error).length);
  assert.equal(results.filter(r=>r.error).length,0);
} finally {await browser.close()}
