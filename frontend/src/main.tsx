import React, {
  createContext,
  lazy,
  Suspense,
  useContext,
  useEffect,
  useRef,
  useState,
} from "react";
import type { FormEvent } from "react";
import { createRoot } from "react-dom/client";
import {
  BrowserRouter,
  Link,
  Navigate,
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
import { Feedback, Icon, LoadingState } from "./components/presentation";
import { createDesignTheme } from "./styles/theme";
import { V2BrowserEntry, v2ReadingReturnKey } from "./v2-browser-entry";
import { isPilotPage, usesWorkspaceVisuals } from "./v2-ui-pilot";
import "./style.css";
import "./styles/v2-shell.css";

const DesignSystem = import.meta.env.DEV ? lazy(() => import("./design-system")) : null;
const BrowserReference = import.meta.env.DEV && import.meta.env.VITE_BIZATLAS_V2_WEB_PREVIEW === "true"
  ? lazy(() => import("./v2-reference-preview")) : null;
const BrowserGovernance = import.meta.env.VITE_BIZATLAS_V2_GOVERNANCE === "true"
  ? lazy(() => import("./v2-governance")) : null;
const browserReadingEnabled = import.meta.env.VITE_BIZATLAS_V2_READING === "true";
const browserAccountEnabled = import.meta.env.VITE_BIZATLAS_V2_ACCOUNT === "true";
const BrowserReading = browserReadingEnabled || browserAccountEnabled
  ? lazy(() => import("./v2-reading")) : null;
const browserPlanning = import.meta.env.VITE_BIZATLAS_V2_PLANNING === "true";
const browserAssistantHistory = import.meta.env.VITE_BIZATLAS_V2_ASSISTANT_HISTORY === "true";
const browserDirectLogin = BrowserReading && import.meta.env.VITE_BIZATLAS_V2_DIRECT_LOGIN === "true";
const designTheme = createDesignTheme();
const pilotTheme = createDesignTheme(true);
const DraftWorkspace = lazy(() => import("./draft-editor"));
const AssistantWorkspace = lazy(() => import("./assistant-workspace"));

const MapPage = lazy(() =>
  import("./map-page").then((m) => ({ default: m.MapPage })),
);
const DetailPage = lazy(() =>
  import("./knowledge").then((m) => ({ default: m.DetailPage })),
);
const DesignIndex = lazy(() =>
  import("./knowledge").then((m) => ({ default: m.DesignIndex })),
);
const ProjectPlanning = lazy(() => import("./project-planning"));
const WorkbenchPrototype = lazy(() =>
  import("./prototypes").then((m) => ({ default: m.WorkbenchPrototype })),
);

const SessionContext = createContext<Session | null>(null);
export const useSession = () => useContext(SessionContext)!;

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
            <NavLink to="/assistant">AI 业务助手</NavLink>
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
                    <>
                      <Link to="/manage" onClick={() => setAccount(false)}>知识管理</Link>
                      <Link to="/workbench" onClick={() => setAccount(false)}>知识生产工作台</Link>
                    </>
                  )}
                  {DesignSystem && (
                    <Link to="/dev/design-system" onClick={() => setAccount(false)}>设计系统</Link>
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
        <Suspense fallback={<LoadingState message="正在载入页面…" />}>
          <Routes>
            <Route path="/" element={<HomePage />} />
            <Route path="/map/:topic?" element={<MapPage />} />
            <Route path="/library" element={<Library />} />
            <Route path="/domains/:code" element={<DomainPage />} />
            <Route path="/terms/:code?" element={<TermsPage />} />
            <Route path="/search" element={<SearchPage />} />
            <Route path="/knowledge/:id/:version?" element={<DetailPage />} />
            <Route path="/design" element={<DesignIndex />} />
            <Route path="/plan" element={<ProjectPlanning />} />
            <Route path="/assistant" element={<AssistantWorkspace />} />
            <Route path="/manage/review/:reviewId" element={session.permissions.includes("WORKSPACE_ADMIN") ?
              <DraftWorkspace /> : <Feedback message="当前账号没有知识管理权限" />} />
            <Route path="/manage/:id?" element={session.permissions.includes("WORKSPACE_ADMIN") ?
              <DraftWorkspace /> : <Feedback message="当前账号没有知识管理权限" />} />
            {DesignSystem && <Route path="/dev/design-system" element={<DesignSystem />} />}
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

function Entry() {
  const { pathname, search } = useLocation();
  const navigate = useNavigate();
  useEffect(() => {
    if ((!BrowserReading && !BrowserGovernance) || (pathname !== "/map/atlas" && pathname !== "/manage" && pathname !== "/account")) return;
    const target = sessionStorage.getItem(v2ReadingReturnKey);
    sessionStorage.removeItem(v2ReadingReturnKey);
    if (target && /^\/(?:account|design|search|terms(?:\/[a-z0-9.-]+)?|plan|assistant|workbench|manage(?:\/tasks|\/imports|\/review\/[1-9][0-9]*|\/[a-f0-9-]{36})?|map(?:\/[a-z0-9./-]+)?|(?:knowledge|domains)\/[a-z0-9./-]+)?(?:\?[^#]*)?(?:#[a-zA-Z0-9_-]+)?$/.test(target)) navigate(target, { replace: true });
  }, [navigate, pathname]);
  if (BrowserReading && ((browserAccountEnabled && pathname === "/account") || browserReadingEnabled && (pathname === "/" || pathname === "/search" || pathname === "/terms" || pathname.startsWith("/terms/") || pathname === "/map" || pathname === "/design" || (browserPlanning && pathname === "/plan")
      || (browserAssistantHistory && pathname === "/assistant")
      || pathname.startsWith("/map/") || pathname.startsWith("/knowledge/") || pathname.startsWith("/domains/")))) {
    return isPilotPage(pathname, search)
      ? <V2Shell><BrowserReading /></V2Shell>
      : <Suspense fallback={<LoadingState message="正在连接 V2 网关…" />}><BrowserReading /></Suspense>;
  }
  if (BrowserGovernance && (pathname === "/workbench" || pathname === "/manage" || pathname.startsWith("/manage/"))) {
    return usesWorkspaceVisuals(pathname)
      ? <V2Shell><BrowserGovernance /></V2Shell>
      : <Suspense fallback={<LoadingState message="正在连接 V2 网关…" />}><BrowserGovernance /></Suspense>;
  }
  if (BrowserReference && pathname === "/dev/v2-reference") {
    return <Suspense fallback={<LoadingState message="正在连接 V2 网关…" />}><BrowserReference /></Suspense>;
  }
  if (BrowserReading || BrowserGovernance) {
    return <Navigate replace to={browserReadingEnabled ? "/map/atlas" : BrowserGovernance ? "/manage" : "/account"} />;
  }
  return <App />;
}

function V2Shell({ children }: { children: React.ReactNode }) {
  const { pathname, search } = useLocation();
  const [open, setOpen] = useState(false);
  const toggle = useRef<HTMLButtonElement>(null);
  const navId = "v2-main-navigation";
  const close = () => setOpen(false);
  const readingNavigation = [
    { to: "/search", label: "搜索", icon: "search" },
    { to: "/terms", label: "术语" },
    { to: "/map/atlas", label: "业务地图" },
    { to: "/design", label: "产品设计" },
    ...(browserPlanning ? [{ to: "/plan", label: "系统规划" }] : []),
    ...(browserAssistantHistory ? [{ to: "/assistant", label: "业务助手" }] : []),
  ];
  const context = new URLSearchParams(search);
  // 知识编辑器用 beforeunload 保护未保存内容，导航离开编辑区时保留浏览器确认。
  const reloadDocument = pathname.startsWith("/manage/");
  const release = context.get("release");
  const purpose = context.get("purpose");
  const catalogueSource = /^\/(?:knowledge|map|domains|design|search|terms)(?:\/|$)/.test(pathname);
  const discoveryRelease = catalogueSource && release && /^[1-9][0-9]*$/.test(release)
    && purpose !== "SYSTEM_PLAN" && purpose !== "FORMAL_REVIEW"
    ? `?release=${release}` : "";
  return <div className="v2-ui-pilot">
    <a className="skip" href="#v2-main">跳到内容</a>
    <header className="v2-site-header" onKeyDown={(event) => {
      if (event.key === "Escape" && open) { close(); toggle.current?.focus(); }
    }}>
      <div className="v2-site-frame">
        <Link className="v2-site-brand" to="/" reloadDocument={reloadDocument} onClick={close} aria-label="BizAtlas V2 首页">
          <span className="v2-site-mark"><Icon name="atlas" size={22} /></span><span>BizAtlas <b>V2</b></span>
        </Link>
        <button ref={toggle} className="v2-site-toggle button" type="button" aria-expanded={open}
          aria-controls={navId} onClick={() => setOpen(!open)}><Icon name={open ? "close" : "list"} />{open ? "收起" : "导航"}</button>
        <nav id={navId} className="v2-site-navigation" aria-label="主导航" data-open={open}>
          {readingNavigation.map(({ to, label, icon }) => <NavLink key={to}
            reloadDocument={reloadDocument}
            to={/^\/(?:search|terms|map|design)(?:\/|$)/.test(to) ? to + discoveryRelease : to} onClick={close}
            className={to === "/map/atlas" && /^\/(?:map|domains)(?:\/|$)/.test(pathname) ? "is-section" : undefined}>
            {icon && <Icon name={icon} size={17} />}{label}
          </NavLink>)}
          {BrowserGovernance && <NavLink to="/manage" reloadDocument={reloadDocument} onClick={close}
            className={pathname === "/workbench" ? "is-section" : undefined}>知识管理</NavLink>}
        </nav>
        {browserAccountEnabled && <NavLink className="v2-site-account" to="/account" reloadDocument={reloadDocument} onClick={close}>
          <Icon name="user" size={18} /><span>我的账号</span>
        </NavLink>}
      </div>
    </header>
    <ConfigProvider theme={pilotTheme}>
      <Suspense fallback={<main id="v2-main" className="v2-reading-main" tabIndex={-1}><LoadingState message="正在连接 V2 网关…" /></main>}>
        {children}
      </Suspense>
    </ConfigProvider>
  </div>;
}

createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <QueryClientProvider client={cache}>
      <ConfigProvider locale={zhCN} theme={designTheme}>
        <BrowserRouter>
          {browserDirectLogin ? <V2BrowserEntry><Entry /></V2BrowserEntry> : <Entry />}
        </BrowserRouter>
      </ConfigProvider>
    </QueryClientProvider>
  </React.StrictMode>,
);
