package bizatlas.v2.production.application;

import bizatlas.v2.production.application.ContentTasks.Delivery;
import bizatlas.v2.production.application.ContentTasks.Target;

/** 权威核验检查当前授权、探索发行及冻结模块成员，Production 不读取权威库。 */
public interface ContentTaskEvidence {
    Decision verify(DraftCaller caller, Delivery delivery, Target target);

    enum Decision { VERIFIED, FORBIDDEN, MISSING, CLASSIFICATION, UNAVAILABLE }
}
