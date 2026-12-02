import { useState } from "react";
import { useSearchParams } from "react-router";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Button, Card, Descriptions, Form, Input, Space } from "antd";
import { ApiProblem } from "./api";
import { Feedback, LoadingState, PageHeader } from "./components/presentation";

const api = "/api/v2/web";
const signIn = "/oauth2/authorization/bizatlas-v2-web";
const prefix = ["v2-browser-preview"] as const;
const modulePattern = /^module(?:\.[a-z0-9][a-z0-9-]*)+$/;
const messages: Record<number, string> = {
  400: "请核对发行号和模块标识。",
  401: "请登录后查询参考目录。",
  403: "当前账号没有参考目录读取权限。",
  404: "此发行未登记该模块。请核对发行号和模块标识。",
  429: "查询过于频繁，请稍后重试。",
  503: "目录服务暂时不可用，请稍后重试。",
};

type Selection = { release: string; module: string };
type Session = { headerName: string; csrfToken: string };
type Entry = {
  sequence: number;
  sourceSha256: string;
  topic: string;
  moduleKey: string;
  title: string;
  summary: string;
};

async function request<T>(path: string, init?: RequestInit) {
  let response: Response;
  try {
    response = await fetch(api + path, { credentials: "same-origin", cache: "no-store", ...init });
  } catch (error) {
    if (init?.signal?.aborted) throw error;
    throw new ApiProblem(503, "PREVIEW_UNAVAILABLE", messages[503]);
  }
  if (!response.ok) throw new ApiProblem(response.status, "PREVIEW_REQUEST_FAILED", messages[response.status] || messages[503]);
  if (response.status === 204) return undefined as T;
  return await response.json().catch(() => {
    throw new ApiProblem(502, "PREVIEW_BAD_RESPONSE", messages[503]);
  }) as T;
}

function validRelease(release: string) {
  return /^[1-9]\d{0,9}$/.test(release) && Number(release) <= 2_147_483_647;
}

export default function V2ReferencePreview() {
  const [params, setParams] = useSearchParams();
  const release = params.get("release") || "";
  const module = params.get("module") || "";
  const selectionValid = validRelease(release) && module.length <= 191 && modulePattern.test(module);
  const client = useQueryClient();
  const [cancelled, setCancelled] = useState<string>();
  const address = `${release}/${module}`;
  const session = useQuery<Session, ApiProblem>({
    queryKey: [...prefix, "session"], queryFn: ({ signal }) => request("/session", { signal }),
  });
  const entryKey = [...prefix, "catalog", release, module];
  const entry = useQuery<Entry, ApiProblem>({
    queryKey: entryKey,
    queryFn: ({ signal }) => request(`/catalog/releases/${release}/modules/${encodeURIComponent(module)}`, { signal }),
    enabled: session.isSuccess && selectionValid && cancelled !== address,
  });
  const logout = useMutation({ mutationFn: async () => {
    const credentials = await request<Session>("/session");
    return request<void>("/logout", { method: "POST", headers: { [credentials.headerName]: credentials.csrfToken } });
  }, onSuccess: async () => {
    await client.cancelQueries({ queryKey: prefix });
    await client.resetQueries({ queryKey: prefix });
  } });

  return (
    <main className="content-frame">
      <PageHeader title="V2 参考目录" description="按发行号定位模块并核对目录来源。"
        actions={session.isSuccess && <Button loading={logout.isPending} onClick={() => logout.mutate()}>退出预览会话</Button>} />
      {logout.isError && <Feedback error message="退出未完成，请重试。" />}
      {session.isPending ? <LoadingState message="正在连接 V2 网关…" /> : session.isError ? (
        <Feedback error={session.error.status !== 401} message={session.error.message}>
          {session.error.status === 401 ? <Button type="primary" href={signIn}>登录 V2</Button>
            : <Button onClick={() => session.refetch()}>重新连接</Button>}
        </Feedback>
      ) : (
        <Space orientation="vertical" size="large" style={{ display: "flex" }}>
          <Card>
            <Form<Selection> key={address} layout="vertical" initialValues={{ release, module }} onFinish={(values) => {
              setCancelled(undefined);
              if (values.release === release && values.module === module) void entry.refetch();
              else setParams(values);
            }}>
              <Form.Item label="发行号" name="release" rules={[{ validator: (_, value: string) => validRelease(value || "")
                ? Promise.resolve() : Promise.reject(new Error("请输入有效的发行号，例如 81。")) }]}>
                <Input inputMode="numeric" maxLength={10} />
              </Form.Item>
              <Form.Item label="模块标识" name="module" rules={[{ required: true, pattern: modulePattern, message: "请输入有效的模块标识。" }]}>
                <Input maxLength={191} placeholder="module.manufacturing.plm-change" />
              </Form.Item>
              <Space wrap>
                <Button type="primary" htmlType="submit" loading={entry.isFetching}>查询模块</Button>
                {entry.isFetching && <Button onClick={() => {
                  setCancelled(address);
                  void client.cancelQueries({ queryKey: entryKey, exact: true });
                }}>取消查询</Button>}
              </Space>
            </Form>
          </Card>
          {cancelled === address ? <Feedback message="查询已取消，可以使用原条件重新查询。" />
            : entry.isFetching ? <LoadingState message="正在读取指定发行…" />
            : entry.isError ? <Feedback error message={entry.error.message}>
                {entry.error.status === 401 ? <Button href={signIn}>重新登录</Button>
                  : entry.error.status >= 500 || entry.error.status === 429 ? <Button onClick={() => entry.refetch()}>重试</Button> : null}
              </Feedback>
            : entry.data && <Card title={entry.data.title}>
                <p>{entry.data.summary}</p>
                <Descriptions column={1} items={[
                  { key: "release", label: "发行", children: `R${entry.data.sequence}` },
                  { key: "module", label: "模块", children: entry.data.moduleKey },
                  { key: "topic", label: "专题", children: entry.data.topic },
                  { key: "sha", label: "来源摘要", children: <code style={{ overflowWrap: "anywhere" }}>{entry.data.sourceSha256}</code> },
                ]} />
              </Card>}
        </Space>
      )}
    </main>
  );
}
