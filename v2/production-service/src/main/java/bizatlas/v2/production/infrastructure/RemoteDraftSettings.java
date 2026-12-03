package bizatlas.v2.production.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 起草与助手来源读取共享已登记的内部目标。是否允许发送外部材料仍由业务用例逐次判断。 */
@ConfigurationProperties("bizatlas.production")
record RemoteDraftSettings(boolean remoteDraftEnabled, String assistantOrigin) {}
