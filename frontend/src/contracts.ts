export interface Ref {
  workspace: string;
  id: string;
  version: number;
}
export interface Release {
  workspace: string;
  channel: "EXPLORE" | "FORMAL";
  sequence: number;
  selection: "CURRENT" | "PINNED";
  taxonomyVersion: string;
}
export interface Session {
  username: string;
  activeWorkspace: string;
  workspaces: { key: string; label: string }[];
  permissions: string[];
}
export type Lifecycle =
  | "DRAFT"
  | "IN_REVIEW"
  | "PUBLISHED"
  | "DEPRECATED"
  | "WITHDRAWN";
export type Applicability = "MATCH" | "NO_MATCH" | "UNKNOWN";
export type Page<T> = { items: T[]; nextCursor: string | null };
export interface Summary {
  ref: Ref;
  type: string;
  title: string;
  summary: string;
  readingBrief?: string;
  channel: Release["channel"];
  lifecycle: Lifecycle;
  evidenceStatus: string;
  capabilityLevel?: string;
  classification: { primaryDomain: string; facets: Record<string, string[]> };
}
export interface Topic {
  key: string;
  title: string;
  definition: string;
  gap: string;
  status: "CANDIDATE" | "PLANNED";
  count: number;
  domainCodes: string[];
}
export interface Domain {
  code: string;
  title: string;
  definition: string;
  taxonomyVersion: string;
  topicKeys: string[];
  status: Topic["status"];
  count: number;
}
export interface DomainDetail {
  domain: Domain;
  mapViews: string[];
  knowledge: Page<Summary>;
  gaps: { title: string; topic: string }[];
}
export interface Home {
  domains: Domain[];
  featured: Summary[];
  views: string[];
  topics: Topic[];
  release?: Release;
}
export interface Term {
  code: string;
  domain: string;
  label: string;
  definition: string;
  aliases: string[];
  related: Ref[];
}
export interface Facet {
  dimension: string;
  buckets: { code: string; label: string; count: number }[];
}
export interface Search extends Page<Summary> {
  terms: Term[];
  facets: Facet[];
  total: number;
  gap?: string;
}
export const CAPABILITY_NODE_KIND = { group: "GROUP", planned: "PLANNED", knowledge: "KNOWLEDGE" } as const;

export interface MapNode {
  key: string;
  parentKey: string | null;
  label: string;
  definition?: string;
  nodeKind: (typeof CAPABILITY_NODE_KIND)[keyof typeof CAPABILITY_NODE_KIND];
  status: Topic["status"];
  hasChildren: boolean;
  level?: string;
  topic?: string;
  domain?: string;
  ref?: Ref;
  gap?: string;
}
export interface ModuleSummary {
  key: string;
  title: string;
  domain: string;
  status: Topic["status"];
  count: number;
  description?: string;
  counts?: Record<string, number>;
  depth?: "D1" | "D2" | "D3";
  solution?: boolean;
  availability?: "READABLE" | "PLANNED" | "NO_READABLE_REFERENCE";
}
export interface ModuleOverview extends ModuleSummary {
  guides?: ModuleGuide[];
  inapplicable?: Record<string, string>;
  definition?: string;
  objects: string[];
  lifecycle: string[];
  gaps: string[];
  counts: Record<string, number>;
  knowledge: Summary[];
  menus: {
    terminal: string;
    role: string;
    entries: { path: string[]; title: string; ref: Ref }[];
  }[];
  dependencies: {
    source: Ref;
    sourceTitle: string;
    target: Ref;
    targetTitle: string;
    reason: string;
    strength: "HARD" | "SOFT";
    conditions?: Record<string, "ANY" | (string | boolean)[]>;
  }[];
}
export interface MapResult {
  view: string;
  version: number;
  taxonomyVersion: string;
  nodes: MapNode[];
  moduleGroups: { title: string; modules: ModuleSummary[] }[];
  module?: ModuleOverview;
  flows: Summary[];
  flowViews?: Record<string, FlowPresentation>;
  release?: Release;
  truncated: boolean;
  nextCursor: string | null;
}
export interface FlowPresentation {
  kind: "FORWARD" | "REVERSE" | "LIFECYCLE" | "CROSS_SYSTEM";
  separator: "ARROW" | "SEMICOLON";
  primary?: boolean;
  steps: { label: string; lane: string; related?: string[]; guide?: FlowStepGuide }[];
  branches: { clause: number; step: number }[];
  transitions?: { from: string; to: string; evidence: string }[];
}
export interface LearningLink {
  ref: string;
  title: string;
  purpose: string;
}
export interface FlowStepGuide {
  step: string;
  why: string;
  responsibility: string;
  inputs: string;
  operation: string;
  rule: string;
  output: string;
  recovery: string;
  example: string;
  links: LearningLink[];
}
export interface ModuleGuide {
  key: string;
  title: string;
  chapters: {
    key: string;
    title: string;
    audience: "business" | "product" | "engineering";
    paragraphs: string[];
    example?: string;
    links: LearningLink[];
  }[];
}
export interface Section {
  key: string;
  label: string;
  format: "TEXT" | "MARKDOWN" | "STRUCTURED";
  text?: string;
  value?: unknown;
  provenance: {
    kind: "OWN" | "INHERITED" | "OVERRIDDEN";
    ref: Ref;
    path: string;
    base?: Ref;
  };
}
export interface Evidence {
  sourceKey: string;
  label: string;
  locator: string;
  stance: string;
  publicUrl?: string;
}
export interface Claim {
  key: string;
  text: string;
  kind: string;
  declaredLevel: string;
  effectiveLevel: string;
  evidence: Evidence[];
}
export interface Edge {
  ref: Ref;
  source: Ref;
  target: Ref;
  sourceTitle: string;
  targetTitle: string;
  type: string;
  reason: string;
  strength?: "HARD" | "SOFT";
  applicability: Applicability;
  conditions?: Record<string, "ANY" | (string | boolean)[]>;
  declaredLevel: string;
}
export interface DesignExample {
  prototype?: {
    layout: "MOBILE" | "WORKSPACE" | "DASHBOARD" | "LIST";
    steps: { key: string; label: string; description: string; fields: string[]; actions: string[] }[];
  };
  regions?: { key: string; label: string; purpose?: string }[];
  fields?: {
    key: string;
    label: string;
    fieldType: string;
    sortable?: boolean;
    format?: string;
    description?: string;
    permission?: string;
    emptyText?: string;
    sample?: string;
  }[];
  filters?: {
    key: string;
    label: string;
    componentType: string;
    matchType: string;
    bindsTo: string;
  }[];
  actions?: {
    key: string;
    label: string;
    position: string;
    permission?: string;
    precondition?: string;
    functionRef?: string;
    onSuccess?: string;
  }[];
  bulk?: { selection: string; failureMode: string; confirmScope: boolean };
  pagination?: { mode: string; pageSize?: number };
  sort?: { field: string; order: string; tieBreaker?: boolean }[];
  form?: {
    key: string;
    label: string;
    fieldType: string;
    required?: boolean;
    constraints?: string[];
  }[];
  metrics?: {
    key: string;
    label: string;
    metricRef: string;
    chart?: "VALUE" | "TREND" | "BAR" | "TABLE";
  }[];
  states?: { key: string; label: string; message: string; recovery?: string }[];
  rules?: { ref: string; note?: string }[];
  references?: (string | Ref)[];
}
export interface HybridBillingExample {
  baseFeeCents: number;
  includedCalls: number;
  overageUnit: number;
  overageUnitFeeCents: number;
  seats: number;
  seatFeeCents: number;
  calls: number;
}
export interface KnowledgeReading {
  brief: string;
  audiences: Record<"operations" | "product" | "engineering", { title: string; text: string }[]>;
  terms: { term: string; meaning: string }[];
  example: {
    title: string;
    setup: string;
    steps: string[];
    outcome: string;
    condition: string;
    hybridBilling?: HybridBillingExample;
    funnel?: { label: string; value: number }[];
    comparison?: {
      title: string;
      unit: string;
      columns: string[];
      rows: { label: string; values: number[]; explanation: string }[];
    };
    illustration?: {
      assetId: string;
      title: string;
      alt: string;
      provenance: "ORIGINAL";
      reuse: "AUTHORIZED_RESEARCH";
      scope: string;
      annotations: { label: string; text: string }[];
    };
  };
  gaps: string[];
  routes?: { title: string; description: string }[];
}
export interface AuthoredBlock {
  kind: "TEXT" | "TABLE" | "FLOW" | "CASE" | "PROTOTYPE";
  title: string;
  columns: string[];
  rows: string[][];
}
export interface AuthoredImage {
  id: string;
  caption: string;
  alt: string;
  reuse: "ORIGINAL" | "LICENSED";
  sourceUrl?: string;
  permissionNote: string;
}
export interface AuthoredContent {
  blocks?: AuthoredBlock[];
  images: AuthoredImage[];
  base?: { id: string; version: number; release: number };
}
export interface Detail {
  summary: Summary;
  projectionVersion: number;
  bodySchema: number;
  viewStatus: "COMPLETE" | "INCOMPLETE";
  scope: string;
  applicability: Applicability;
  release: Release;
  representation: "RAW" | "RESOLVED";
  sections: Section[];
  claims: Claim[];
  references: Ref[];
  relations: Edge[];
  designExample?: DesignExample;
  reading?: KnowledgeReading;
  flowView?: FlowPresentation;
  authoredContent?: AuthoredContent;
}
export interface VersionEntry {
  ref: Ref;
  state: "AVAILABLE" | "WITHDRAWN";
  channels: string[];
  release: Release;
}
