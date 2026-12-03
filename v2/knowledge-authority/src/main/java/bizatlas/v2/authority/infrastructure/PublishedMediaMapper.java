package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.PublishedMediaStore;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 使用与发布权威共用的 MyBatis 数据源，参与可见性策略快照。 */
@Mapper
interface PublishedMediaMapper extends PublishedMediaStore {
    @Override
    Snapshot snapshot(@Param("workspace") String workspace, @Param("exact") ExactKnowledge exact, @Param("channel") String channel);

    @Override
    List<Image> images(@Param("workspace") String workspace, @Param("exact") ExactKnowledge exact, @Param("channel") String channel);

    @Override
    Binary image(@Param("workspace") String workspace, @Param("exact") ExactKnowledge exact, @Param("channel") String channel,
                 @Param("asset") String asset);
}
