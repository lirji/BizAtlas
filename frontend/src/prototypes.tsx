import { useMemo, useState } from "react";
import { Checkbox, Select, Tabs } from "antd";
import { Link } from "react-router";
import pack from "../../knowledge-data/packages/solution.marketplace-shop.json";
import imports from "../../fixtures/import/scenarios.json";
import { refLink, useRead } from "./api";
import type { Home, Search } from "./contracts";
import { Breadcrumb, Feedback, Icon, Load, PageHeader, Status, TableScroll } from "./components/presentation";

const roles: Record<string, string> = {
  REQUIRED: "必选",
  RECOMMENDED: "推荐",
  OPTIONAL: "可选",
};
const statuses: Record<string, string> = {
  COMPLETED: "完成",
  PARTIAL: "部分成功",
  REJECTED: "需修复",
};

export function PlanPrototype() {
  const cards = useRead<Search>("/search?domain=domain.shop&limit=50");
  const home = useRead<Home>("/home");
  const [selected, setSelected] = useState<string[]>(
    pack.members.filter((x) => x.role === "REQUIRED").map((x) => x.ref),
  );
  const [group, setGroup] = useState("ALL");
  const selection = useMemo(
    () => pack.members.filter((m) => selected.includes(m.ref)),
    [selected],
  );
  return (
    <>
      <Breadcrumb current="系统能力规划" />
      <PageHeader title="系统能力规划" description={pack.title}
        eyebrow={<span className="prototype-tag"><Icon name="flask" size={16} /> 可交互设计原型</span>}
        actions={<span className="badge badge-draft">研究组合</span>}
      />
      <Load state={cards}>
        {(data) => {
          const visible = new Map(data.items.map((item) => [item.ref.id + "@" + item.ref.version, item]));
          const available = selection.filter((item) => visible.has(item.ref));
          const name = (ref: string) => visible.get(ref)?.title || "此选集未取得可读精确版本";
          const release = home.data?.release?.sequence;
          return (
            <div className="prototype-layout">
              <div>
                <div className="context-band">
                  <div>
                    <strong>业务范围</strong>
                    <p>{pack.scope}</p>
                  </div>
                  <span className="badge">多商家电商</span>
                </div>
                <div className="section-head">
                  <h2>能力与知识参考</h2>
                  <Select
                    aria-label="成员用途"
                    value={group}
                    onChange={setGroup}
                    options={[
                      { label: "全部用途", value: "ALL" },
                      ...Object.entries(roles).map(([value, label]) => ({
                        value,
                        label,
                      })),
                    ]}
                    style={{ width: 130 }}
                  />
                </div>
                <TableScroll label="系统复用范围">
                  <table>
                    <thead>
                      <tr>
                        <th>选用</th>
                        <th>知识与精确版本</th>
                        <th>用途</th>
                      </tr>
                    </thead>
                    <tbody>
                      {pack.members
                        .filter((m) => group === "ALL" || m.role === group)
                        .map((m) => (
                          <tr key={m.ref}>
                            <td>
                              <Checkbox
                                aria-label={"选用 " + name(m.ref)}
                                checked={selected.includes(m.ref) && visible.has(m.ref)}
                                disabled={!visible.has(m.ref)}
                                onChange={(e) =>
                                  setSelected((values) =>
                                    e.target.checked
                                      ? [...values, m.ref]
                                      : values.filter((x) => x !== m.ref),
                                  )
                                }
                              />
                            </td>
                            <td>
                              {visible.has(m.ref) ? <Link to={refLink(visible.get(m.ref)!.ref, release)}>{name(m.ref)}</Link> : <span className="muted">{name(m.ref)}</span>}
                              {visible.has(m.ref) && <small className="table-sub">{m.ref}</small>}
                            </td>
                            <td>{roles[m.role]}</td>
                          </tr>
                        ))}
                    </tbody>
                  </table>
                </TableScroll>
              </div>
              <aside className="side-info">
                <h2>组合预览</h2>
                <p>已选 {available.length} 项可读知识</p>
                <Link to="/map?view=systems">按业务系统浏览</Link>
                <ul>
                  {available.map((x) => (
                    <li key={x.ref}>{name(x.ref)}</li>
                  ))}
                </ul>
                <h2>业务缺口</h2>
                <ul>
                  {pack.gaps.map((g) => (
                    <li key={g}>{g}</li>
                  ))}
                </ul>
                <h2>包依赖</h2>
                <ul>
                  {pack.dependsOn.map((p) => (
                    <li key={p}>{p}</li>
                  ))}
                </ul>
                <button
                  className="button"
                  disabled={!available.length}
                  onClick={() => {
                    const exportData = {
                      use: "RESEARCH",
                      prototype: true,
                      source: pack.id + "@" + pack.version,
                      release: release,
                      selected: available,
                      gaps: pack.gaps,
                    };
                    const url = URL.createObjectURL(
                      new Blob([JSON.stringify(exportData, null, 2)], {
                        type: "application/json",
                      }),
                    );
                    const a = document.createElement("a");
                    a.href = url;
                    a.download = "bizatlas-研究组合.json";
                    a.click();
                    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
                  }}
                >
                  下载研究组合
                </button>
              </aside>
            </div>
          );
        }}
      </Load>
    </>
  );
}

export function WorkbenchPrototype() {
  const state = useRead<Home>("/home");
  const [caseId, setCaseId] = useState(imports[0]?.id || "");
  const [stepNo, setStep] = useState(0);
  const fixture = imports.find((i) => i.id === caseId);
  const step = fixture?.steps[stepNo];
  return (
    <>
      <Breadcrumb current="知识生产工作台" />
      <PageHeader title="知识生产工作台" description="按专题查询建设缺口，预览导入结果与条目修复位置。"
        eyebrow={<span className="prototype-tag"><Icon name="flask" size={16} /> 可交互设计原型</span>}
      />
      <Tabs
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
