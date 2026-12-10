import type { ThemeConfig } from "antd";

/** Ant Design 用实际颜色计算悬停、选中与禁用状态，输入取自已载入的 CSS Tokens。 */
export function createDesignTheme(pilot = false): ThemeConfig {
  const style = getComputedStyle(document.documentElement);
  function token(name: string) {
    return style.getPropertyValue(`--${name}`).trim();
  }
  function pixels(name: string) {
    const value = token(name);
    return parseFloat(value) * (value.endsWith("rem") ? parseFloat(style.fontSize) : 1);
  }
  return {
    token: {
      fontFamily: token("font-family-ui"),
      fontFamilyCode: token("font-family-mono"),
      fontSize: pixels("font-size-control"),
      fontSizeSM: pixels("font-size-label"),
      lineHeight: Number(token("line-height-control")),
      colorPrimary: token(pilot ? "color-atlas-primary" : "color-primary"),
      colorInfo: token(pilot ? "color-atlas-primary" : "color-info"),
      colorSuccess: token("color-success"),
      colorWarning: token("color-warning"),
      colorError: token("color-danger"),
      colorText: token(pilot ? "color-atlas-text" : "color-text-primary"),
      colorTextHeading: token(pilot ? "color-atlas-ink" : "color-text-heading"),
      colorTextSecondary: token(pilot ? "color-atlas-muted" : "color-text-secondary"),
      colorTextPlaceholder: token("color-text-secondary"),
      colorTextDisabled: token("color-disabled-text"),
      colorBgContainer: token("color-bg-surface"),
      colorBgLayout: token(pilot ? "color-atlas-canvas" : "color-bg-page"),
      colorBgContainerDisabled: token("color-disabled-bg"),
      colorBorder: token("color-border-control"),
      colorBorderSecondary: token(pilot ? "color-atlas-line" : "color-border"),
      borderRadius: pixels("radius-control"),
      lineWidth: pixels("border-width"),
      controlHeight: pixels("control-height"),
      controlHeightSM: pixels("control-height-sm"),
      controlHeightLG: pixels("control-height-lg"),
      controlOutline: token("color-primary-border"),
      fontWeightStrong: Number(token("font-weight-semibold")),
      controlItemBgActive: token("color-primary-light"),
      controlItemBgHover: token("color-bg-subtle"),
      boxShadowSecondary: token("shadow-popover"),
      zIndexPopupBase: Number(token("z-overlay")),
      motionDurationFast: token("motion-fast"),
      motionDurationMid: token("motion-normal"),
      motionDurationSlow: token("motion-slow"),
      motion: !window.matchMedia("(prefers-reduced-motion: reduce)").matches,
    },
    components: {
      Button: { fontWeight: Number(token("font-weight-medium")) },
      Segmented: { trackBg: token("color-bg-subtle"), itemSelectedBg: token("color-bg-surface") },
    },
  };
}

/** JS 联动沿用当前 CSS 布局断点，避免键盘和滚动行为早于对应布局切换。 */
export function atOrBelowBreakpoint(name: "compact" | "split" | "module") {
  const width = getComputedStyle(document.documentElement).getPropertyValue(`--bp-${name}`).trim();
  return window.matchMedia(`(max-width: ${width})`).matches;
}
