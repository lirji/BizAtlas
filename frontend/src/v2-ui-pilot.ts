const knowledgeEnabled = import.meta.env.VITE_BIZATLAS_V2_KNOWLEDGE_UI === "true";
const discoveryEnabled = import.meta.env.VITE_BIZATLAS_V2_DISCOVERY_UI === "true";
const workspaceEnabled = import.meta.env.VITE_BIZATLAS_V2_WORKSPACE_UI === "true";
const enabled = import.meta.env.VITE_BIZATLAS_V2_UI_PILOT === "true";
const refundId = "ux.aftersale.split-refund-desk";
const refundRelease = "81";
const refundVersion = "1";

export const pilotRefundPath = `/knowledge/${refundId}/${refundVersion}`;
export const pilotRefundHref = `${pilotRefundPath}?release=${refundRelease}`;

export function isPilotRefund(pathname: string, search: string) {
  const params = new URLSearchParams(search);
  const purpose = params.get("purpose");
  return enabled && pathname === pilotRefundPath && params.get("release") === refundRelease
    && (!purpose || ["EXPLORATION", "RESEARCH", "DESIGN_REFERENCE"].includes(purpose));
}

export function usesKnowledgeReader(pathname: string, search: string) {
  return (knowledgeEnabled && /^\/knowledge\/[^/]+(?:\/[^/]+)?$/.test(pathname)) || isPilotRefund(pathname, search);
}

export function isPilotPage(pathname: string, search: string) {
  return (enabled && pathname === "/") || usesKnowledgeReader(pathname, search)
    || usesDiscoveryVisuals(pathname) || usesWorkspaceVisuals(pathname);
}

export function usesDiscoveryVisuals(pathname: string) {
  return discoveryEnabled && /^\/(?:map|domains|design|search|terms)(?:\/|$)/.test(pathname);
}

export function usesWorkspaceVisuals(pathname: string) {
  return workspaceEnabled && /^\/(?:plan|assistant|account|manage|workbench)(?:\/|$)/.test(pathname);
}
