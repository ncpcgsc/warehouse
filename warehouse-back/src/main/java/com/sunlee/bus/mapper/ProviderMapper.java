package com.sunlee.bus.mapper;

import com.sunlee.bus.entity.Provider;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * <p>
 * InnoDB free: 9216 kB Mapper 接口
 * </p>
 *
 * @author sunlee
 * @since 2026-03-15
 */
public interface ProviderMapper extends BaseMapper<Provider> {

    /**
     * 根据供应商id删除商品信息
     * @param id
     */
    void deleteGoodsByProviderId(@Param("pid") Integer id);

    /**
     * 根据供应商id删除商品进货信息
     * @param id
     */
    void deleteInportByProviderId(@Param("pid") Integer id);

    /**
     * 根据供应商id删除商品退货信息
     * @param id
     */
    void deleteOutPortByProviderId(@Param("pid") Integer id);

    /**
     * 统计该供应商名下的入库单数（v1.7.3 删除守卫用）。
     *
     * <p>存在历史脏数据时可能为 NULL，故用 IFNULL 兜 0。
     *
     * @param pid 供应商ID
     * @return 未删除的入库单条数
     */
    @Select("SELECT IFNULL(COUNT(*), 0) FROM bus_inport WHERE providerid = #{pid} AND isdelete = 0")
    long countInportByProviderId(@Param("pid") Integer pid);

    /**
     * 统计该供应商名下的退货单数（v1.7.3 删除守卫用）。
     *
     * @param pid 供应商ID
     * @return 未删除的退货单条数
     */
    @Select("SELECT IFNULL(COUNT(*), 0) FROM bus_outport WHERE providerid = #{pid} AND isdelete = 0")
    long countOutportByProviderId(@Param("pid") Integer pid);

}
