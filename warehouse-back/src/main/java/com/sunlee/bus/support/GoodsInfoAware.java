package com.sunlee.bus.support;

/**
 * 商品快照信息可回填契约：明细行可被批量填充商品名称/编码/规格。
 *
 * <p><b>用途</b>：调拨明细（{@code TransferItem}）、领用明细（{@code RequisitionItem}）等
 * 都需要"查商品主数据 → 把名称/编码/规格回填到明细行"这一操作。
 * 定义统一契约后，{@link GoodsBatchSupport#fillGoodsInfo(java.util.List)} 可以一次实现、多处复用，
 * 不必在每个 Service 里各写一遍循环。
 *
 * <p><b>自类型泛型 {@code T} 的必要性</b>：本系统实体使用 Lombok
 * {@code @Accessors(chain = true)}，setter 返回 {@code this}（即具体实体类型）而非 {@code void}。
 * Java 不允许"返回具体类型"的方法重写"返回 void"的方法，因此接口方法必须声明为返回 {@code T}，
 * 实现类以 {@code implements GoodsInfoAware<自身类型>} 的方式绑定。
 *
 * <p><b>注意</b>：被填充的三个字段必须在实体上标注
 * {@code @TableField(exist = false)}，否则 MyBatis-Plus 会把它们当作真实列拼进 SQL。
 *
 * @param <T> 实现自身的类型，用于支持链式 setter
 * @author sunlee
 */
public interface GoodsInfoAware<T> {

    /**
     * 获取明细行关联的商品ID。
     *
     * @return 商品ID，可能为 null（脏数据）
     */
    Integer getGoodsid();

    /**
     * 回填商品名称（链式）。
     *
     * @param goodsname 商品名称
     * @return 自身，支持链式调用
     */
    T setGoodsname(String goodsname);

    /**
     * 回填商品编码（链式）。
     *
     * @param productcode 商品编码
     * @return 自身，支持链式调用
     */
    T setProductcode(String productcode);

    /**
     * 回填规格型号（链式）。
     *
     * @param size 规格型号
     * @return 自身，支持链式调用
     */
    T setSize(String size);
}
