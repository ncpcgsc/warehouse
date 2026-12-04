package com.sunlee.sys.common;

/**
 * @Author: sunlee
 * @Date: 2026/01/15 21:39
 */
public class Constast {

    /**
     * 状态码  正常 200  错误  -1
     */
    public static final Integer OK=200;
    public static final Integer ERROR=-1;

    /**
     * 随机初始/重置口令的字符集（v1.8.60）。
     *
     * <p>刻意剔除易混淆字符 0/O、1/l/I：临时口令需要人工抄写或口头告知，
     * 混淆字符是「抄错导致锁死」的主要来源。字符集 56 个，长度 10 → 约 58 bit 熵。
     */
    private static final String PWD_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";

    /** 随机初始/重置口令长度 */
    private static final int PWD_LENGTH = 10;

    /** 线程安全（SecureRandom 内部同步），可作为静态常量复用 */
    private static final java.security.SecureRandom PWD_RANDOM = new java.security.SecureRandom();

    /**
     * 生成随机初始口令（v1.8.60，取代原固定常量 {@code USER_DEFAULT_PWD="123456"}）。
     *
     * <p><b>为什么必须改</b>：固定默认口令意味着「知道同事登录名即可登录」，
     * 在局域网部署形态下等同于横向渗透的零成本入口；PBKDF2 再强也救不了弱口令。
     *
     * <p><b>明文只出现一次</b>：由调用方在本次响应中返回给管理员并线下告知用户，
     * 不得写入审计日志、不得落库明文。本项目<b>不</b>做「首次登录强制改密」，
     * 因此管理员必须确保口令送达本人。
     *
     * @return 10 位随机口令，仅含 {@link #PWD_ALPHABET} 中的字符
     */
    public static String randomInitialPwd() {
        StringBuilder sb = new StringBuilder(PWD_LENGTH);
        for (int i = 0; i < PWD_LENGTH; i++) {
            sb.append(PWD_ALPHABET.charAt(PWD_RANDOM.nextInt(PWD_ALPHABET.length())));
        }
        return sb.toString();
    }

    /**
     * 菜单可用状态  0不可用   1可用
     */
    public static final Integer AVAILABLE_TRUE = 1;
    public static final Integer AVAILABLE_FALSE = 0;

    /**
     * 菜单和权限类型   menu  菜单   permission  权限
     */
    public static final String TYPE_MENU = "menu";
    public static final String TYPE_PERMISSION = "permission";

    /**
     * 用户类型   0 超级管理员   1 系统用户
     */
    public static final Integer USER_TYPE_SUPER = 0;
    public static final Integer USER_TYPE_NORMAL = 1;

    /**
     * 菜单是否展开 0不展开  1展开
     */
    public static final Integer OPEN_TRUE = 1;
    public static final Integer OPEN_FALSE = 0;

    /**
     * 商品默认图片
     */
    public static final String DEFAULT_IMG_GOODS = "/images/noDefaultImage.jpg";

    /**
     * hash散列次数
     */
    public static final Integer HASHITERATIONS = 2;

    /**
     * 用户默认图片
     */
    public static final String DEFAULT_IMG_USER="/images/defaultUserTitle.jpg";
}
