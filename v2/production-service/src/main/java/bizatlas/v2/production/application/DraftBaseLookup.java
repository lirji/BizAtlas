package bizatlas.v2.production.application;

import java.util.Map;
import java.util.Set;

import bizatlas.v2.production.application.DraftReadStore.Base;

/** 知识权威公开的精确基准复核能力。调用和结果均属于本次操作。 */
public interface DraftBaseLookup {
    String REFERENCE_WORKSPACE = "reference";

    /** 返回仍可由当前作者使用的精确基准及知识类型。缺席的基准不可用来创建工作稿。 */
    Receipt verify(DraftCaller caller, Set<Base> candidates);

    enum Decision { CHECKED, FORBIDDEN, UNAVAILABLE }
    record Receipt(Decision decision, Map<Base, String> allowed) {}
}
