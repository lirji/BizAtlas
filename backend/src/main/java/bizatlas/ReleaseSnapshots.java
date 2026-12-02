package bizatlas;

import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.row;

import org.springframework.stereotype.Component;


/** 在线发行复用不可变清单。文件批次前进时只携带当前在线条目。 */
@Component
class ReleaseSnapshots {
    static final long FIRST_ONLINE = 1_000_000_000L;
    static final String ONLINE_PREFIX = "editor.";
    private static final String EXPLORE = "EXPLORE";
    private final ReviewMapper reviews;
    private final SeedMapper seed;

    ReleaseSnapshots(ReviewMapper reviews, SeedMapper seed) {
        this.reviews = reviews;
        this.seed = seed;
    }

    record Snapshot(long id, long sequence) {}

    /** 调用方持有权限写栅栏，排除指针被并发写入。 */
    Snapshot extend(long space, long actor, long template, long taxonomy, long lastSequence,
                    Long onlineManifest, Long replacedItem) {
        long sequence = Math.max(FIRST_ONLINE, lastSequence + 1);
        var row = row("workspace_id", space, "channel", EXPLORE, "sequence_no", sequence, "taxonomy_id", taxonomy, "author_id", actor);
        seed.manifest(row);
        long id = number(row, "id");
        reviews.copyCards(template, id, replacedItem, false);
        if (onlineManifest != null) reviews.copyCards(onlineManifest, id, null, true);
        reviews.copyRelations(template, id);
        reviews.copyCollections(template, id);
        return new Snapshot(id, sequence);
    }

    void setHead(long space, long id) {
        seed.head(row("workspace_id", space, "channel", EXPLORE, "manifest_id", id));
    }
}
