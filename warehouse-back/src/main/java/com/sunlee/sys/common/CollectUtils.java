package com.sunlee.sys.common;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * 集合工具：集中规避 JDK {@code Collectors.toMap} 在业务代码里的两个已知陷阱。
 *
 * <p><b>陷阱一（严重）</b>：{@code Collectors.toMap} 内部走 {@code Map.merge(key, value, merger)}，
 * 而 {@code HashMap#merge} 规定 <b>value 为 null 时直接抛 NullPointerException</b>。
 * 本项目大量「ID → 名称」映射都写成
 * {@code list.stream().collect(Collectors.toMap(Xxx::getId, Xxx::getName))}，
 * 而这些名称字段在 DDL 中<b>均为 {@code DEFAULT NULL}</b>
 * （{@code customername} / {@code providername} / {@code goodsname} / {@code catename} /
 * {@code productcode} / {@code sys_dept.name} / {@code sys_user.name}）。
 * 一旦某条脏数据名称为 NULL，整个列表接口抛 NPE → 落到全局兜底返回「系统繁忙」。
 *
 * <p><b>陷阱二</b>：key 重复时抛 {@code IllegalStateException}。本类的 toNameMap 采用
 * 「后者覆盖前者」语义，天然容忍重复 key。
 *
 * <p>统一走本工具后，名称为空时映射为空串（前端展示为空白），不会中断整个列表查询。
 *
 * @author sunlee
 */
public final class CollectUtils {

    private CollectUtils() {
    }

    /**
     * 构建「ID → 名称」映射，null 名称兜底为空串，重复 key 后者覆盖前者。
     *
     * <p>替代 {@code list.stream().collect(Collectors.toMap(kFn, vFn))} 的 null-safe 写法。
     *
     * @param list        源集合，为 null 或空时返回空 Map
     * @param keyMapper   键提取器（一般取主键 ID），结果为 null 的元素会被跳过
     * @param nameMapper  名称提取器，结果为 null 时兜底为 {@code ""}
     * @param <T>         元素类型
     * @param <K>         键类型
     * @return 不可变语义的空 Map（list 为空时）或新建的 HashMap
     */
    public static <T, K> Map<K, String> toNameMap(Collection<T> list,
                                                  Function<T, K> keyMapper,
                                                  Function<T, String> nameMapper) {
        if (list == null || list.isEmpty()) {
            return Collections.emptyMap();
        }
        // v1.8.78 边界保护：size()*2 在超大集合（>2^30）会 int 溢出为负，
        // 导致 HashMap 构造器抛 IllegalArgumentException；用 long 计算后夹到上限。
        int cap = (int) Math.min(Integer.MAX_VALUE - 8, Math.max(16L, (long) list.size() * 2));
        Map<K, String> map = new HashMap<>(cap);
        for (T element : list) {
            if (element == null) {
                continue;
            }
            K key = keyMapper.apply(element);
            if (key == null) {
                continue;
            }
            String name = nameMapper.apply(element);
            map.put(key, name == null ? "" : name);
        }
        return map;
    }
}
