# 同一构拟批次的 Markdown 交换载荷

本样例只用于验证格式和本批引用。

~~~json
{
  "batchId": "batch.fixture-normal",
  "revision": 1,
  "schemaVersion": 1,
  "taxonomyVersion": "seed-1",
  "cards": [
    {
      "id": "scn.fixture.submit",
      "version": 1,
      "type": "SCENARIO",
      "title": "提交测试资料",
      "summary": "提交测试资料",
      "classification": {
        "topic": "b-end",
        "domain": "domain.admin"
      },
      "scope": "只用于协议构拟验证",
      "owner": "构拟编辑",
      "state": "DRAFT",
      "body": {
        "actorTrigger": "构拟编辑打开表单",
        "path": "提交构拟标题",
        "outcome": "收到草稿状态"
      },
      "claims": [
        {
          "id": "c1",
          "kind": "TO_VERIFY",
          "level": "E0",
          "text": "构拟输入"
        }
      ]
    },
    {
      "id": "fn.fixture.submit",
      "version": 1,
      "type": "FUNCTION",
      "title": "保存构拟标题",
      "summary": "保存构拟标题",
      "classification": {
        "topic": "b-end",
        "domain": "domain.admin"
      },
      "scope": "只用于协议构拟验证",
      "owner": "构拟编辑",
      "state": "DRAFT",
      "body": {
        "inputs": "标题",
        "behavior": "校验后限定范围保存",
        "outcome": "显示回执"
      },
      "claims": [
        {
          "id": "c1",
          "kind": "TO_VERIFY",
          "level": "E0",
          "text": "构拟输入"
        }
      ]
    }
  ],
  "relations": [
    {
      "id": "rel.fixture.realized",
      "version": 1,
      "type": "REALIZED_BY",
      "source": "local:scn.fixture.submit",
      "target": "local:fn.fixture.submit",
      "reason": "验证同批引用",
      "state": "DRAFT",
      "evidenceLevel": "E0"
    }
  ]
}
~~~
