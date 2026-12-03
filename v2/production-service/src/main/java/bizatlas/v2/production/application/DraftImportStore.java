package bizatlas.v2.production.application;

import java.util.List;

/** Production 持有的冻结交换件和条目回执。主键由调用者的作者及空间共同确定。 */
public interface DraftImportStore {
    /** 批次修订与上传命令都绑定同一个有效作者作用域。 */
    Batch batch(Key key);
    Batch byCommand(DraftReadStore.Scope scope, String command);
    int create(Upload upload);

    /** 仅 Production 自己的已导入项和当前工作区已有知识会拦住新的无基准草稿。 */
    Entry prior(DraftReadStore.Scope scope, String itemKey);
    boolean existingKnowledge(DraftReadStore.Scope scope, String stableId);

    /** 逐项计划和写入效果在各自事务中落盘。 */
    List<Entry> items(Key key);
    Entry item(Key key, int position);
    int add(Key key, Entry entry);
    int freeze(Key key, String command, byte[] selection, String plan, String from, String to);
    int save(Key key, Entry entry, String from, String running);
    int finish(Key key, String from, String to);

    record Key(DraftReadStore.Scope scope, String batchId, long revision) {}
    record Upload(Key key, byte[] digest, byte[] preview, String command, String artifact, String payload, String raw, String status) {}
    record Batch(long id, String batchId, long revision, String status, String payload, String plan,
                 String inputHex, String previewHex, String selectionHex) {}
    record Entry(int position, String itemKey, String state, String digestHex, String code, String pointer, String draftId) {
        Entry withResult(String result, String issue, String ref) {
            return new Entry(position, itemKey, result, digestHex, issue, pointer, ref);
        }
    }
}
