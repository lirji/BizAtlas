import React from "react";
import type { ReactNode } from "react";
import { Link } from "react-router";

export function Icon({ name, size = 18 }: { name: string; size?: number }) {
  const paths: Record<string, ReactNode> = {
    atlas: (
      <>
        <path d="M4 6.5 9 4l6 2.5L20 4v13.5l-5 2.5-6-2.5L4 20zM9 4v13.5M15 6.5V20" />
        <path d="m5.8 11.6 1.3-.7m4.2 1.2 1.4.6m4.3-1.8 1.2-.6" />
      </>
    ),
    search: (
      <>
        <circle cx="10.8" cy="10.8" r="6.2" />
        <path d="m16 16 4 4" />
      </>
    ),
    arrow: <path d="M4 12h15m-5-5 5 5-5 5" />,
    chevron: <path d="m9 6 6 6-6 6" />,
    close: <path d="m6 6 12 12M18 6 6 18" />,
    home: <path d="m3 11 9-8 9 8M5 10v10h5v-6h4v6h5V10" />,
    user: <><circle cx="12" cy="8" r="3.3" /><path d="M5 20v-1a7 5 0 0 1 14 0v1" /></>,
    link: <><path d="m10 14 4-4M9 16l-1 1a3.5 3.5 0 1 1-5-5l4-4a3.5 3.5 0 0 1 5 0M15 8l1-1a3.5 3.5 0 0 1 5 5l-4 4a3.5 3.5 0 0 1-5 0" /></>,
    globe: (
      <>
        <circle cx="12" cy="12" r="8.5" />
        <path d="M4 12h16M12 4c4 3 4 13 0 16-4-3-4-13 0-16" />
      </>
    ),
    shop: (
      <>
        <path d="M4 10 6 5h12l2 5M5 11v8h14v-8M8 10v2m4-2v2m4-2v2M9 19v-5h6v5" />
      </>
    ),
    gift: (
      <>
        <path d="M4 10h16v4H4zm2 4v6h12v-6M12 10v10" />
        <path d="M12 10C4 10 7 3 10 6l2 4zm0 0c8 0 5-7 2-4l-2 4z" />
      </>
    ),
    window: (
      <>
        <rect x="4" y="5" width="16" height="14" rx="2" />
        <path d="M4 9h16m-12 4h1m3 0h5m-9 3h9" />
      </>
    ),
    mobile: (
      <>
        <rect x="7" y="3" width="10" height="18" rx="2" />
        <path d="M11 17h2" />
      </>
    ),
    people: (
      <>
        <circle cx="10" cy="9" r="3" />
        <path d="M4 19v-1c0-4 12-4 12 0v1M16 6a3 3 0 0 1 0 6m2 3c2 1 2 2 2 4" />
      </>
    ),
    chart: (
      <>
        <path d="M4 5v15h16m-12-4 4-4 3 2 5-6" />
      </>
    ),
    code: <path d="m8 7-5 5 5 5m8-10 5 5-5 5m-3-12-2 14" />,
    book: (
      <>
        <path d="M4 5h7v14H4zm9 0h7v14h-7M7 8h1m8 0h1m-10 4h1m8 0h1" />
      </>
    ),
    flask: (
      <path d="M9 4h6m-5 0v6l-5 8a1 1 0 0 0 1 2h12a1 1 0 0 0 1-2l-5-8V4m-6 12h8" />
    ),
    layout: (
      <>
        <rect x="3" y="5" width="18" height="14" rx="2" />
        <path d="M3 9h18M9 9v10" />
      </>
    ),
    list: <path d="M5 7h14M5 12h14M5 17h14" />,
    branch: (
      <>
        <circle cx="7" cy="5" r="2" />
        <circle cx="7" cy="19" r="2" />
        <circle cx="17" cy="7" r="2" />
        <path d="M7 7v10m10-8c0 5-10 5-10 7" />
      </>
    ),
    box: <path d="m4 8 8-4 8 4v8l-8 4-8-4zM4 8l8 5 8-5m-8 5v7" />,
    lock: (
      <>
        <rect x="5" y="10" width="14" height="10" rx="2" />
        <path d="M8 10V8a4 4 0 1 1 8 0v2" />
      </>
    ),
  };
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.65"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      {paths[name] || paths.atlas}
    </svg>
  );
}

export function Status({ value }: { value: string }) {
  const labels: Record<string, string> = {
    CANDIDATE: "研究候选",
    PLANNED: "待建设",
    DRAFT: "草稿",
    PUBLISHED: "正式发布",
    IN_REVIEW: "审核中",
    DEPRECATED: "已停用",
    WITHDRAWN: "已撤回",
    UNASSESSED: "有效证据待核验",
    MATCH: "适用",
    NO_MATCH: "不适用",
    UNKNOWN: "适用性待确认",
    AVAILABLE: "可阅读",
  };
  return (
    <span className={"badge badge-" + value.toLowerCase()}>
      {labels[value] || value}
    </span>
  );
}

export function Feedback({
  message,
  children,
  error = false,
}: {
  message: string;
  children?: ReactNode;
  error?: boolean;
}) {
  return (
    <div className="feedback" role={error ? "alert" : undefined}>
      <Icon name="book" size={24} />
      <p>{message}</p>
      {children}
    </div>
  );
}

export function Load<T>({
  state,
  children,
}: {
  state: {
    data?: T;
    isPending: boolean;
    error: Error | null;
    refetch: () => unknown;
  };
  children: (data: T) => ReactNode;
}) {
  if (state.isPending) return <LoadingState />;
  if (state.error)
    return (
      <Feedback message={state.error.message} error>
        <button className="button" onClick={() => state.refetch()}>
          重试
        </button>
      </Feedback>
    );
  return state.data === undefined ? (
    <Feedback message="暂时没有可读内容" />
  ) : (
    children(state.data)
  );
}

export function Breadcrumb({
  current,
  parents = [],
  reloadDocument = false,
}: {
  current: string;
  parents?: { label: string; to: string }[];
  reloadDocument?: boolean;
}) {
  return (
    <nav className="breadcrumb" aria-label="当前位置">
      <Link to="/" reloadDocument={reloadDocument}>首页</Link>
      {parents.map((p) => (
        <React.Fragment key={p.to}>
          <Icon name="chevron" size={13} />
          <Link to={p.to} reloadDocument={reloadDocument}>{p.label}</Link>
        </React.Fragment>
      ))}
      <Icon name="chevron" size={13} />
      <span>{current}</span>
    </nav>
  );
}


export function LoadingState({ message = "正在加载知识…" }: { message?: string }) {
  return <div className="loading" role="status">{message}</div>;
}

export function PageHeader({ title, description, eyebrow, actions }: {
  title: string;
  description?: string;
  eyebrow?: ReactNode;
  actions?: ReactNode;
}) {
  return (
    <header className="page-header">
      <div>
        {eyebrow}
        <h1>{title}</h1>
        {description && <p>{description}</p>}
      </div>
      {actions}
    </header>
  );
}

export function TableScroll({ label, children }: { label: string; children: ReactNode }) {
  return <div className="table-scroll" role="region" aria-label={label} tabIndex={0}>{children}</div>;
}
