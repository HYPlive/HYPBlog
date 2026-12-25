package top.hyp.model.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;
import lombok.Setter;
import top.hyp.util.JacksonUtils;

import java.util.Date;

/** 仅映射管理页面所需字段，客户端密钥及令牌摘要不进入查询结果。 */
@Getter
@Setter
public class McpGrantView {
    private Long id;
    private Long version;
    private String clientId;
    private String clientName;
    private String username;
    private String remark;
    private String status;
    private String publishPolicy;
    private String resource;
    private String grantId;
    private String revokeReason;
    private Date authTime;
    private Date expireTime;
    private Date lastUsedTime;
    private Date revokeTime;
    private Date clientExpireTime;
    @JsonIgnore private String scopesJson;
    @JsonIgnore private String originalScopesJson;

    public String[] getScopes() {
        return JacksonUtils.readValue(scopesJson, String[].class);
    }

    public String[] getOriginalScopes() {
        return JacksonUtils.readValue(originalScopesJson, String[].class);
    }
}
