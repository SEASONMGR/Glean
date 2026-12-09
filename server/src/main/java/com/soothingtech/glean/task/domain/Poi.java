package com.soothingtech.glean.task.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * 本地地点词典条目，对应表 {@code poi}（V7）。
 *
 * <p>只存"用户自己的取件点/楼宇"这类少量地名，不做全量地址库，
 * 也不调用任何外部地图服务（#32 硬约束）。
 */
@Entity
@Table(name = "poi")
public class Poi {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "name", nullable = false, length = 64)
    private String name;

    /** 别名数组，可直接写 JSON 数组字面量（jsonb 列） */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "aliases", nullable = false)
    private List<String> aliases = new ArrayList<>();

    @Column(name = "area", length = 32)
    private String area;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Poi() {
    }

    public Poi(UUID userId, String name, List<String> aliases, String area, boolean enabled) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.name = name;
        this.aliases = aliases == null ? new ArrayList<>() : new ArrayList<>(new LinkedHashSet<>(aliases));
        this.area = area;
        this.enabled = enabled;
        this.createdAt = OffsetDateTime.now();
        this.updatedAt = this.createdAt;
    }

    /** 参与匹配的全部写法：正式名 + 别名，按长度降序（长词优先，避免"驿站"抢先匹配掉"菜鸟驿站"） */
    public List<String> matchTerms() {
        LinkedHashSet<String> all = new LinkedHashSet<>();
        if (name != null && !name.isBlank()) {
            all.add(name);
        }
        if (aliases != null) {
            for (String alias : aliases) {
                if (alias != null && !alias.isBlank()) {
                    all.add(alias);
                }
            }
        }
        return all.stream()
                .sorted((a, b) -> Integer.compare(b.length(), a.length()))
                .toList();
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getName() {
        return name;
    }

    public List<String> getAliases() {
        return aliases;
    }

    public String getArea() {
        return area;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
