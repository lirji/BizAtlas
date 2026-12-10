import { useState } from "react";
import type { ReactNode } from "react";
import { Pagination } from "antd";
import { Icon } from "./components/presentation";
import "./styles/v2-workspaces.css";

export function WorkspaceHeading({ title, icon, description, actions }: {
  title: string; icon?: string; description?: string; actions?: ReactNode;
}) {
  return <header className="workspace-heading">
    <div>
      <h2>{icon && <Icon name={icon} size={19} />}{title}</h2>
      {description && <p>{description}</p>}
    </div>
    {actions && <div className="workspace-heading-actions">{actions}</div>}
  </header>;
}

export function WorkspaceMeta({ label, children }: { label: string; children: ReactNode }) {
  return <div className="workspace-meta"><dt>{label}</dt><dd>{children}</dd></div>;
}

export function useWorkspacePage<T>(items: readonly T[]) {
  const [page, setPage] = useState(1);
  const [pageSize, setSize] = useState(12);
  const visiblePage = Math.max(1, Math.min(page, Math.ceil(items.length / pageSize)));
  const pagination = items.length > 12 ? <Pagination
    current={visiblePage} pageSize={pageSize} total={items.length}
    pageSizeOptions={[12, 24, 48]} showSizeChanger showQuickJumper={items.length > pageSize * 3}
    showTotal={(total, range) => `本列表第 ${range[0]}–${range[1]} 项，共 ${total} 项`}
    onChange={(next, size) => {
      setPage(size === pageSize ? next : 1);
      setSize(size);
    }}
  /> : null;
  return {
    visible: items.slice((visiblePage - 1) * pageSize, visiblePage * pageSize),
    pager: pagination && <div className="workspace-pagination" aria-label="列表分页">{pagination}</div>,
    resetPage: () => setPage(1),
  };
}
