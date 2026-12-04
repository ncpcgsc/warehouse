package com.sunlee.sys.common;


import lombok.extern.slf4j.Slf4j;
import net.sourceforge.pinyin4j.PinyinHelper;
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType;
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat;
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType;
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType;
import net.sourceforge.pinyin4j.format.exception.BadHanyuPinyinOutputFormatCombination;
/**
 * 拼音工具类
 *
 * @Author: sunlee
 * @Date: 2026/03/15 10:29
 */
@Slf4j
public class PinyinUtils {

    /**
     *  返回一个拼音字符串，并且首字母大写
     */
    public static String getPingYin(String inputString) {
        HanyuPinyinOutputFormat format = new HanyuPinyinOutputFormat();
        format.setCaseType(HanyuPinyinCaseType.LOWERCASE);
        format.setToneType(HanyuPinyinToneType.WITHOUT_TONE);
        format.setVCharType(HanyuPinyinVCharType.WITH_V);
        String output = "";
        if (inputString != null && inputString.length() > 0 && !"null".equals(inputString)) {
            char[] input = inputString.trim().toCharArray();
            try {
                for (int i = 0; i < input.length; i++) {
                    if (java.lang.Character.toString(input[i]).matches("[\\u4E00-\\u9FA5]+")) {
                        String[] temp = PinyinHelper.toHanyuPinyinStringArray(input[i], format);
                        output += firstPinyin(temp, input[i]);
                    } else {
                        output += java.lang.Character.toString(input[i]);
                    }
                }
            } catch (BadHanyuPinyinOutputFormatCombination e) {
                log.warn("拼音转换异常: {}", e.getMessage());
            }
        } else {
            return "*";
        }
        return output;
    }

    /**
     * v1.8.53 候选 / E-02：从 pinyin4j 的候选数组中安全取首个拼音。
     *
     * <p>原实现直接 {@code temp[0]}：对字典未收录的汉字（生僻字、CJK 扩展区字符）
     * {@code toHanyuPinyinStringArray} 会返回 {@code null} 或空数组，于是 NPE /
     * {@code ArrayIndexOutOfBoundsException} 冒泡成 /user/changeChineseToPinyin 接口 500。
     * 该异常只 catch 了 {@code BadHanyuPinyinOutputFormatCombination}，兜不住。
     *
     * <p>处置：无可用拼音时<b>保留原字符</b>，不吞字、不替换占位符 ——
     * 「姓名 → 登录名拼音」的输出长度与输入一致，便于人工核对；同时留 warn 便于定位字典缺口。
     *
     * <p>抽成包级静态方法，是为了让真实字典里难以稳定复现的
     * {@code null / 空数组 / 含 null / 空串} 分支能被单测直接覆盖，
     * 而不必 mock 静态 API（也更利于拦截实验做逐点活性验证）。
     */
    static String firstPinyin(String[] temp, char original) {
        if (temp != null && temp.length > 0 && temp[0] != null && !temp[0].isEmpty()) {
            return temp[0];
        }
        log.warn("拼音字典未收录该汉字，保留原字符: {}", original);
        return java.lang.Character.toString(original);
    }

}
