package top.hyp.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import top.hyp.model.vo.McpGrantView;

import java.util.List;

@Mapper
public interface McpGrantMapper {
    long countActive();

    List<McpGrantView> list(@Param("keyword") String keyword, @Param("status") String status);

    McpGrantView find(@Param("id") long id, @Param("lock") boolean lock);

    int updateRemark(@Param("id") long id, @Param("remark") String remark);

    int updateScopes(@Param("id") long id, @Param("scopes") String scopes,
                     @Param("canPublish") boolean canPublish);

    int updatePublishPolicy(@Param("id") long id, @Param("policy") String policy);
}
