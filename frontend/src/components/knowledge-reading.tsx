import type { ReactNode } from "react";
import { Icon } from "./presentation";

export type ReadingFact = { title: string; icon: string; body: ReactNode };
export type ReadingPanel = { key: string; title: string; icon: string; content: ReactNode };

export function firstSentence(text?: string) {
  // 概览沿用首个原句，全文及约束留在对应章节核对。
  return text?.split(/(?<=[。！？；])|\n/)[0]?.trim();
}

export function KnowledgeSection({ title, icon, children }: { title: string; icon?: string; children: ReactNode }) {
  return <section className="knowledge-reader-section">
    <h3>{icon && <Icon name={icon} size={20} />}{title}</h3>
    {children}
  </section>;
}
