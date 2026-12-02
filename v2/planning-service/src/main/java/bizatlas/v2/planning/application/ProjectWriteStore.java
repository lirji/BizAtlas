package bizatlas.v2.planning.application;

import java.util.List;
import java.util.Set;

import bizatlas.v2.planning.application.ProjectReadStore.Scope;

/** 项目写入端口，历史快照与修订头在同一事务维护。 */
public interface ProjectWriteStore {
    /** 写入先锁策略修订，按最新身份和发行成员判定。 */
    long lockEpoch();

    /** 只读取同工作空间内的探索发行。 */
    Release release(Scope scope, long sequence);

    /** 指定工作空间和精确发行当前仍读得到的候选知识引用。 */
    List<String> readableReferences(Scope scope, long manifest, Set<String> candidates);

    /** 查询调用者拥有的项目。 */
    Head project(Scope scope, String key);

    /** 精确请求重放对应的持久化修订。 */
    Saved replay(long project, String request);

    /** 创建项目后再追加首个不可变快照。 */
    int create(Scope scope, String key, String title, long release);

    /** 只有原修订匹配时推进项目头。 */
    int advance(Scope scope, long project, int revision);

    /** 原请求键与修订号均由数据库唯一约束。 */
    int append(long project, int revision, String request, String context);

    record Release(long id, String catalog) {}
    record Head(long id, String title, long release, int revision) {}
    record Saved(int revision, String context) {}
}
