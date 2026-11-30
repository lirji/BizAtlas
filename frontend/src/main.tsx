import React, {
  createContext,
  lazy,
  Suspense,
  useContext,
  useEffect,
  useRef,
  useState,
} from "react";
import type { FormEvent, ReactNode } from "react";
import { createRoot } from "react-dom/client";
import {
  BrowserRouter,
  Link,
  NavLink,
  Route,
  Routes,
  useLocation,
  useNavigate,
  useNavigationType,
} from "react-router";
import {
  QueryClient,
  QueryClientProvider,
  useMutation,
  useQueryClient,
} from "@tanstack/react-query";
import { ConfigProvider } from "antd";
import zhCN from "antd/locale/zh_CN";
import { login, logout, useRead } from "./api";
import type { Session } from "./contracts";
import {
  DomainPage,
  HomePage,
  Library,
  SearchPage,
  TermsPage,
} from "./explore";
import "./style.css";

const MapPage = lazy(() =>
  import("./map-page").then((m) => ({ default: m.MapPage })),
);
const DetailPage = lazy(() =>
  import("./knowledge").then((m) => ({ default: m.DetailPage })),
);
const DesignIndex = lazy(() =>
  import("./knowledge").then((m) => ({ default: m.DesignIndex })),
);
const PlanPrototype = lazy(() =>
  import("./prototypes").then((m) => ({ default: m.PlanPrototype })),
);
const WorkbenchPrototype = lazy(() =>
  import("./prototypes").then((m) => ({ default: m.WorkbenchPrototype })),
);

const SessionContext = createContext<Session | null>(null);
export const useSession = () => useContext(SessionContext)!;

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
}: {
  message: string;
  children?: ReactNode;
}) {
  return (
    <div className="feedback">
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
  if (state.isPending)
    return (
      <div className="loading" role="status">
        正在加载知识…
      </div>
    );
  if (state.error)
    return (
      <Feedback message={state.error.message}>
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
}: {
  current: string;
  parents?: { label: string; to: string }[];
}) {
  return (
    <nav className="breadcrumb" aria-label="当前位置">
      <Link to="/">首页</Link>
      {parents.map((p) => (
        <React.Fragment key={p.to}>
          <Icon name="chevron" size={13} />
          <Link to={p.to}>{p.label}</Link>
        </React.Fragment>
      ))}
      <Icon name="chevron" size={13} />
      <span>{current}</span>
    </nav>
  );
}

export function SearchBox({
  initial = "",
  compact = false,
  context,
}: {
  initial?: string;
  compact?: boolean;
  context?: URLSearchParams;
}) {
  const go = useNavigate();
  const [text, setText] = useState(initial);
  const input = useRef<HTMLInputElement>(null);
  useEffect(() => setText(initial), [initial]);
  function submit(event: FormEvent) {
    event.preventDefault();
    const params = new URLSearchParams(context);
    params.delete("cursor");
    params.set("q", text.trim());
    go("/search?" + params);
  }
  return (
    <form
      className={"search-box" + (compact ? " compact-search" : "")}
      role="search"
      onSubmit={submit}
    >
      <Icon name="search" size={compact ? 17 : 22} />
      <input
        ref={input}
        aria-label={compact ? "全局搜索" : "搜索业务知识"}
        placeholder={compact ? "全局搜索" : "搜索业务能力、场景、页面或术语"}
        value={text}
        onChange={(e) => setText(e.target.value)}
        maxLength={200}
      />
      {compact ? (
        <kbd>⌘ K</kbd>
      ) : (
        <button type="submit">
          搜索 <Icon name="arrow" size={16} />
        </button>
      )}
    </form>
  );
}

function LoginScreen({ refresh }: { refresh: (s: Session) => void }) {
  const [username, setUser] = useState("");
  const [password, setPassword] = useState("");
  const mutation = useMutation({
    mutationFn: () => login(username.trim(), password),
    onSuccess: refresh,
  });
  return (
    <main className="login-shell">
      <section className="login-intro">
        <Logo />
        <div>
          <span className="eyebrow">业务知识百科</span>
          <h1>
            理解业务，
            <br />
            找到系统设计的起点。
          </h1>
          <p>沿着领域、能力与场景探索可追溯的业务知识。</p>
        </div>
        <p className="login-note">BizAtlas · 研究知识库</p>
      </section>
      <form
        className="login-form"
        onSubmit={(e) => {
          e.preventDefault();
          mutation.mutate();
        }}
      >
        <h2>登录 BizAtlas</h2>
        <p>登录后访问获准使用的探索知识。</p>
        <label>
          账号
          <input
            autoComplete="username"
            value={username}
            onChange={(e) => setUser(e.target.value)}
            required
          />
        </label>
        <label>
          密码
          <input
            type="password"
            autoComplete="current-password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            required
          />
        </label>
        {mutation.error && (
          <p className="error" role="alert">
            {mutation.error.message}
          </p>
        )}
        <button className="primary-button" disabled={mutation.isPending}>
          {mutation.isPending ? "登录中…" : "登录"}
        </button>
      </form>
    </main>
  );
}

function Logo() {
  return (
    <Link className="wordmark" to="/" aria-label="BizAtlas 首页">
      <span className="brand-icon">
        <Icon name="atlas" size={22} />
      </span>
      <strong>BizAtlas</strong>
    </Link>
  );
}

const scrollOffsets = new Map<string, number>();

function Shell({ session }: { session: Session }) {
  const location = useLocation();
  const navigate = useNavigate();
  const navigationType = useNavigationType();
  const cache = useQueryClient();
  const [account, setAccount] = useState(false);
  const signout = useMutation({
    mutationFn: logout,
    onSuccess: async () => {
      cache.removeQueries({
        predicate: (query) => query.queryKey[0] !== "/session",
      });
      await cache.invalidateQueries({ queryKey: ["/session"] });
      navigate("/");
    },
  });
  useEffect(() => {
    const shortcut = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === "k") {
        event.preventDefault();
        document
          .querySelector<HTMLInputElement>('input[aria-label="全局搜索"]')
          ?.focus();
      }
    };
    window.addEventListener("keydown", shortcut);
    return () => window.removeEventListener("keydown", shortcut);
  }, []);
  useEffect(() => {
    const key = location.key;
    const saved = navigationType === "POP" ? scrollOffsets.get(key) || 0
      : location.state?.preserveScroll ? window.scrollY : 0;
    const track = () => {
      scrollOffsets.set(key, window.scrollY);
      if (scrollOffsets.size > 80) {
        const oldest = scrollOffsets.keys().next().value;
        if (oldest) scrollOffsets.delete(oldest);
      }
    };
    if (!location.hash) window.scrollTo(0, saved);
    // 章节和分享链接在异步知识加载后仍应定位到目标。
    const anchor = () => {
      const target = location.hash && document.getElementById(location.hash.slice(1));
      if (target) target.scrollIntoView();
      return target;
    };
    const observer = new ResizeObserver(() => {
      if (anchor()) observer.disconnect();
      else if (saved > window.scrollY && document.documentElement.scrollHeight >= saved + window.innerHeight) {
        window.scrollTo(0, saved);
        observer.disconnect();
      }
    });
    const main = document.getElementById("main-view");
    if (!anchor() && (location.hash || saved) && main) observer.observe(main);
    window.addEventListener("scroll", track, { passive: true });
    const timeout = window.setTimeout(() => observer.disconnect(), 1200);
    return () => {
      window.removeEventListener("scroll", track);
      observer.disconnect();
      window.clearTimeout(timeout);
    };
  }, [location.key, location.hash, location.state, navigationType]);
  return (
    <SessionContext.Provider value={session}>
      <a className="skip" href="#main-view">
        跳到内容
      </a>
      <header className={"app-header" + (location.pathname.startsWith("/map") ? " app-header-wide" : "")}>
        <div className="nav-frame">
          <Logo />
          <nav className="main-nav" aria-label="主导航">
            <NavLink to="/" end>
              探索
            </NavLink>
            <NavLink to="/map">业务地图</NavLink>
            <NavLink to="/library">业务百科</NavLink>
            <NavLink to="/design">产品设计</NavLink>
            <NavLink to="/plan">系统规划</NavLink>
          </nav>
          <div className="header-tools">
            <SearchBox compact />
            <div className="account">
              <button
                className="avatar"
                aria-expanded={account}
                aria-label="账号菜单"
                onClick={() => setAccount(!account)}
              >
                {session.username.slice(0, 1).toUpperCase()}
              </button>
              {account && (
                <div className="account-menu">
                  <strong>{session.username}</strong>
                  <span>
                    {
                      session.workspaces.find(
                        (w) => w.key === session.activeWorkspace,
                      )?.label
                    }
                  </span>
                  {session.permissions.includes("WORKSPACE_ADMIN") && (
                    <Link to="/workbench" onClick={() => setAccount(false)}>
                      知识生产工作台
                    </Link>
                  )}
                  <button onClick={() => signout.mutate()}>退出登录</button>
                  {signout.error && (
                    <span className="error">{signout.error.message}</span>
                  )}
                </div>
              )}
            </div>
          </div>
        </div>
      </header>
      <main id="main-view" className={"content-frame" + (location.pathname.startsWith("/map") ? " content-wide" : "") + (location.pathname === "/workbench" ? " management-frame" : "")}>
        <Suspense fallback={<div className="loading">正在载入页面…</div>}>
          <Routes>
            <Route path="/" element={<HomePage />} />
            <Route path="/map/:topic?" element={<MapPage />} />
            <Route path="/library" element={<Library />} />
            <Route path="/domains/:code" element={<DomainPage />} />
            <Route path="/terms/:code?" element={<TermsPage />} />
            <Route path="/search" element={<SearchPage />} />
            <Route path="/knowledge/:id/:version?" element={<DetailPage />} />
            <Route path="/design" element={<DesignIndex />} />
            <Route path="/plan" element={<PlanPrototype />} />
            <Route
              path="/workbench"
              element={
                session.permissions.includes("WORKSPACE_ADMIN") ? (
                  <WorkbenchPrototype />
                ) : (
                  <Feedback message="当前账号没有工作台访问权限" />
                )
              }
            />
            <Route
              path="*"
              element={
                <Feedback message="未找到此页面">
                  <Link to="/">返回首页</Link>
                </Feedback>
              }
            />
          </Routes>
        </Suspense>
      </main>
      <footer className="site-footer">
        <span>BizAtlas</span>
        <span>
          业务知识百科 <em>·</em> 研究探索
        </span>
        <Link to="/terms">业务术语</Link>
      </footer>
    </SessionContext.Provider>
  );
}

const cache = new QueryClient({
  defaultOptions: { queries: { retry: false } },
});

function App() {
  const session = useRead<Session>("/session");
  const queryClient = useQueryClient();
  if (session.isPending)
    return <div className="loading">正在连接 BizAtlas…</div>;
  if (session.error?.status === 401)
    return (
      <LoginScreen
        refresh={(data) => queryClient.setQueryData(["/session"], data)}
      />
    );
  if (session.error?.status === 403)
    return (
      <Feedback message={session.error.message}>
        <button
          className="button"
          onClick={async () => {
            await logout();
            queryClient.clear();
            await session.refetch();
          }}
        >
          退出并重新登录
        </button>
      </Feedback>
    );
  if (!session.data)
    return (
      <Feedback message={session.error?.message || "连接失败"}>
        <button className="button" onClick={() => session.refetch()}>
          重新连接
        </button>
      </Feedback>
    );
  return <Shell session={session.data} />;
}

createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <QueryClientProvider client={cache}>
      <ConfigProvider
        locale={zhCN}
        theme={{
          token: {
            colorPrimary: "#1b54aa",
            colorText: "#172843",
            borderRadius: 6,
          },
        }}
      >
        <BrowserRouter>
          <App />
        </BrowserRouter>
      </ConfigProvider>
    </QueryClientProvider>
  </React.StrictMode>,
);
