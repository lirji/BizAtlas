import { useState } from "react";
import { Select, Tabs } from "antd";
import { Link } from "react-router";
import imports from "../../fixtures/import/scenarios.json";
import { useRead } from "./api";
import type { Home } from "./contracts";
import { Breadcrumb, Feedback, Icon, Load, PageHeader, Status, TableScroll } from "./components/presentation";
import { ModuleCompletenessWorkspace } from "./module-completeness";

const statuses: Record<string, string> = {
  COMPLETED: "完成",
  PARTIAL: "部分成功",
  REJECTED: "需修复",
};

export function WorkbenchPrototype() {
  const state = useRead<Home>("/home");
  const [caseId, setCaseId] = useState(imports[0]?.id || "");
  const [stepNo, setStep] = useState(0);
  const [activeTab, setActiveTab] = useState("tasks");
  const fixture = imports.find((i) => i.id === caseId);
  const step = fixture?.steps[stepNo];
  return (
    <>
      <Breadcrumb current="知识生产工作台" />
      <PageHeader title="知识生产工作台"
        description={activeTab === "imports" ? "预览构拟导入结果与条目修复位置。" : "按专题查询模块建设进度和知识缺口。"}
        eyebrow={activeTab === "imports" ? <span className="prototype-tag"><Icon name="flask" size={16} /> 可交互设计原型</span> : undefined}
      />
      <Tabs activeKey={activeTab} onChange={setActiveTab}
        items={[
          {
            key: "tasks",
            label: "建设任务",
            children: (
              <Load state={state}>
                {(home) => (
                  <div className="directory">
                    {home.topics.map((t) => (
                      <Link to={"/map/" + t.key} key={t.key}>
                        <div>
                          <h2>{t.title}</h2>
                          <p>{t.gap}</p>
                        </div>
                        <div className="workbench-topic-meta"><Status value={t.status} /><small>{t.count} 张可读知识</small></div>
                        <Icon name="chevron" size={16} />
                      </Link>
                    ))}
                  </div>
                )}
              </Load>
            ),
          },
          {
            key: "completeness",
            label: "模块完整性",
            children: <ModuleCompletenessWorkspace active={activeTab === "completeness"} />,
          },
          {
            key: "imports",
            label: "导入预览",
            children: (
              <>
                <div className="context-band">
                  <div>
                    <strong>导入测试样例</strong>
                    <p>选择场景和步骤，查看条目状态与修复定位。</p>
                  </div>
                  <span className="badge badge-draft">构拟回执</span>
                </div>
                <div className="prototype-controls">
                  <Select
                    aria-label="导入样例"
                    value={caseId}
                    options={imports.map((i) => ({
                      value: i.id,
                      label: i.id + " · " + (i.steps[0]?.file || ""),
                    }))}
                    onChange={(v) => {
                      setCaseId(v);
                      setStep(0);
                    }}
                    style={{ minWidth: 220 }}
                  />
                  <Select
                    aria-label="执行步骤"
                    value={stepNo}
                    options={(fixture?.steps || []).map((s, i) => ({
                      value: i,
                      label: "步骤 " + (i + 1) + " · " + s.file,
                    }))}
                    onChange={setStep}
                    style={{ minWidth: 220 }}
                  />
                  {step && (
                    <span className="badge">
                      {statuses[step.status] || step.status}
                    </span>
                  )}
                </div>
                {step ? (
                  <TableScroll label="导入预检结果">
                    <table>
                      <thead>
                        <tr>
                          <th>条目</th>
                          <th>结果</th>
                          <th>修复定位</th>
                        </tr>
                      </thead>
                      <tbody>
                        {(step.items || []).map((x, i) => (
                          <tr key={i}>
                            <td>{i + 1}</td>
                            <td>{x.code}</td>
                            <td>{x.pointer || "—"}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </TableScroll>
                ) : (
                  <Feedback message="选择一个导入样例" />
                )}
              </>
            ),
          },
        ]}
      />
    </>
  );
}
