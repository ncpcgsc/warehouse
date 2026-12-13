package com.sunlee.sys.common;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 密码哈希工具：使用 JDK 内置 PBKDF2WithHmacSHA256（无需额外依赖）。
 * 存储格式： pbkdf2$<iterations>$<saltBase64>$<hashBase64>
 * 兼容旧系统的 32 位 MD5（小写十六进制），由 isLegacy 识别。
 */
public final class PasswordUtil {

    private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final int ITERATIONS = 100_000;
    private static final int KEY_LENGTH = 256; // bits
    private static final String PREFIX = "pbkdf2$";

    private PasswordUtil() {
    }

    /** 判断存储值是否为旧系统 MD5（32 位十六进制） */
    public static boolean isLegacy(String stored) {
        return stored != null && stored.matches("^[0-9a-fA-F]{32}$");
    }

    /**
     * 旧系统 Shiro Md5Hash 兼容散列（v1.8.43 收敛三处重复实现）。
     *
     * <p>第 1 次：{@code md5(salt_bytes + source_bytes)}，后续：{@code md5(上一次二进制结果)}，
     * 共 {@code iterations} 次；最终转为小写十六进制（32 字符）。
     * 与登录/二次验证模块的旧 MD5 口径<b>完全一致</b>。
     *
     * @param source     明文密码
     * @param salt       盐（旧系统 salt 列 DEFAULT NULL，传 null 按空串处理）
     * @param iterations 迭代次数（{@code Constast.HASHITERATIONS}）
     * @return 32 位小写十六进制散列
     */
    public static String legacyMd5Hash(String source, String salt, int iterations) {
        String safeSalt = salt != null ? salt : "";
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            md.update(safeSalt.getBytes(StandardCharsets.UTF_8));
            byte[] hash = md.digest(source.getBytes(StandardCharsets.UTF_8));
            for (int i = 1; i < iterations; i++) {
                hash = md.digest(hash);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException("旧密码散列计算失败", e);
        }
    }

    /** 对明文生成 PBKDF2 哈希 */
    public static String hash(String plain) {
        try {
            SecureRandom random = new SecureRandom();
            byte[] salt = new byte[16];
            random.nextBytes(salt);
            PBEKeySpec spec = new PBEKeySpec(plain.toCharArray(), salt, ITERATIONS, KEY_LENGTH);
            try {
                SecretKeyFactory skf = SecretKeyFactory.getInstance(ALGORITHM);
                byte[] hash = skf.generateSecret(spec).getEncoded();
                return PREFIX + ITERATIONS + "$"
                        + Base64.getEncoder().encodeToString(salt) + "$"
                        + Base64.getEncoder().encodeToString(hash);
            } finally {
                // v1.5.3: 明文密码 char[] 用完即清，不在内存残留
                spec.clearPassword();
            }
        } catch (Exception e) {
            throw new RuntimeException("密码散列失败", e);
        }
    }

    /** 校验明文与（非旧）PBKDF2 哈希是否匹配 */
    public static boolean matches(String plain, String stored) {
        if (stored == null || isLegacy(stored)) {
            return false;
        }
        try {
            String[] parts = stored.split("\\$");
            if (parts.length != 4) {
                return false;
            }
            int iterations = Integer.parseInt(parts[1]);
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expected = Base64.getDecoder().decode(parts[3]);
            PBEKeySpec spec = new PBEKeySpec(plain.toCharArray(), salt, iterations, KEY_LENGTH);
            try {
                SecretKeyFactory skf = SecretKeyFactory.getInstance(ALGORITHM);
                byte[] actual = skf.generateSecret(spec).getEncoded();
                return slowEquals(expected, actual);
            } finally {
                // v1.5.3: 同 hash——明文密码用完即清
                spec.clearPassword();
            }
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 密码统一校验入口（v1.8.81）：旧 MD5 与 PBKDF2 双口径的<b>单一真源</b>。
     *
     * <p>此前 {@code LoginController#login} 与 {@code PasswordVerifyService#matchesCurrentUser}
     * 各自维护同一段判定（注释明示"逐行对照复制"），历史上因 salt NULL、大小写比较两处口径
     * 漂移各修过一次。本方法把判定收敛到一处，参数显式传入（不依赖 Constast，避免 common→
     * 业务常量反向依赖）。
     *
     * <p>语义与收敛前两处调用点逐字同构：
     * <ul>
     *   <li>stored 为 null/空串 → false；</li>
     *   <li>旧 MD5（isLegacy）：safeSalt = salt!=null?salt:""，计算后 equalsIgnoreCase 比较；</li>
     *   <li>PBKDF2：委托 {@link #matches(String, String)}。</li>
     * </ul>
     *
     * @param plain      明文密码
     * @param stored     库里存储的哈希（旧 MD5 或 pbkdf2$...）
     * @param salt       旧 MD5 的盐（可为 null，按空串处理）
     * @param iterations 旧 MD5 迭代次数（{@code Constast.HASHITERATIONS}）
     * @return true=密码正确
     */
    public static boolean verify(String plain, String stored, String salt, int iterations) {
        if (stored == null || stored.isEmpty()) {
            return false;
        }
        if (isLegacy(stored)) {
            try {
                return legacyMd5Hash(plain, salt != null ? salt : "", iterations)
                        .equalsIgnoreCase(stored);
            } catch (Exception e) {
                return false;
            }
        }
        return matches(plain, stored);
    }

    /** 防时序攻击的定长比较 */
    private static boolean slowEquals(byte[] a, byte[] b) {
        if (a.length != b.length) {
            return false;
        }
        int result = 0;
        for (int i = 0; i < a.length; i++) {
            result |= a[i] ^ b[i];
        }
        return result == 0;
    }
}
