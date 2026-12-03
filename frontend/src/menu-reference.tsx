import { Link } from "react-router";
import type { ModuleOverview } from "./contracts";
import { refLink } from "./api";
import { Icon } from "./components/presentation";

const TERMINAL: Record<string, string> = {
  "terminal.ops": "运营端",
  "terminal.consumer": "消费者端",
  "terminal.merchant": "商家端",
};
type Entry = ModuleOverview["menus"][number]["entries"][number];

export function MenuReference({ menus, release, linkFor, linkState }: {
  menus: ModuleOverview["menus"];
  release?: number;
  linkFor?: (reference: Entry["ref"]) => string;
  linkState?: Record<string, string>;
}) {
  const href = linkFor ?? ((reference: Entry["ref"]) => refLink(reference, release));
  return (
    <div className="menu-reference-grid">
      {menus.map((menu) => {
        const groups = Map.groupBy(menu.entries, (entry) => entry.path.length > 1 ? entry.path[0] : "");
        return (
          <article className="menu-reference" key={menu.terminal + menu.role}>
            <header><span className="quiet-label">{TERMINAL[menu.terminal] || menu.terminal}</span><h3>{menu.role}</h3></header>
            <ul>
              {[...groups].map(([group, entries]) => group ? (
                <li key={group}>
                  <strong>{group}</strong>
                  <ul>{entries.map((entry) => <MenuEntry key={entry.path.join("/")} entry={entry} href={href(entry.ref)} linkState={linkState} nested />)}</ul>
                </li>
              ) : entries.map((entry) => <MenuEntry key={entry.path.join("/")} entry={entry} href={href(entry.ref)} linkState={linkState} />))}
            </ul>
          </article>
        );
      })}
    </div>
  );
}

function MenuEntry({ entry, href, linkState, nested = false }: {
  entry: Entry; href: string; linkState?: Record<string, string>; nested?: boolean;
}) {
  return (
    <li>
      <Link to={href} state={linkState} aria-label={entry.path.join(" / ")}>
        <span>{entry.path.slice(nested ? 1 : 0).join(" / ")}</span><Icon name="chevron" size={14} />
      </Link>
    </li>
  );
}
