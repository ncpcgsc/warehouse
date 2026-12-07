package com.sunlee.sys.controller;


import lombok.extern.slf4j.Slf4j;
import cn.hutool.core.date.DateUtil;
import cn.hutool.poi.excel.ExcelReader;
import cn.hutool.poi.excel.ExcelUtil;
import com.sunlee.sys.common.AppFileUtils;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 文件上传/下载控制器。
 * 允许的文件类型：仅图片（jpg/jpeg/png/gif/bmp/webp），大小上限由 application.yml 控制（默认10MB）。
 * @Author: sunlee
 * @Date: 2026/04/10 23:46
 */
@RestController
@RequestMapping("file")
@Slf4j
public class FileController {

    /** 允许上传的文件后缀（白名单，仅图片） */
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            ".jpg", ".jpeg", ".png", ".gif", ".bmp", ".webp"
    );

    /** 固定大小上限（与 yml 中 spring.servlet.multipart.max-file-size 保持一致） */
    private static final long MAX_FILE_SIZE = 10 * 1024 * 1024;

    /** ERR-02：Excel 预览单次允许读取的最大行数（含表头），防止 reader.read() 一次读全量导致 OOM */
    static final int MAX_EXCEL_ROWS = 50_000;

    /** OOXML(.xlsx) 的 ZIP 文件头：50 4B 03 04 (PK\x03\x04) */
    private static final byte[] XLSX_MAGIC = {0x50, 0x4B, 0x03, 0x04};
    /** OLE2 / BIFF8(.xls) 的复合文档头：D0 CF 11 E0 A1 B1 1A E1 */
    private static final byte[] XLS_MAGIC = {
            (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
            (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
    };

    /**
     * 文件上传。仅允许图片类型。
     */
    @RequestMapping("uploadFile")
    public Map<String, Object> uploadFile(MultipartFile mf) {
        // 0. 文件存在性检查
        if (mf == null || mf.isEmpty()) {
            throw new BusinessException("上传文件不能为空");
        }

        // 1. 文件大小检查
        if (mf.getSize() > MAX_FILE_SIZE) {
            throw new BusinessException("文件大小不能超过 " + (MAX_FILE_SIZE / 1024 / 1024) + "MB");
        }

        // 2. 文件类型检查（后缀白名单）
        String oldName = mf.getOriginalFilename();
        if (oldName == null || oldName.isEmpty()) {
            throw new BusinessException("文件名不能为空");
        }
        String ext = "";
        int dot = oldName.lastIndexOf('.');
        if (dot >= 0) {
            ext = oldName.substring(dot).toLowerCase();
        }
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new BusinessException("仅支持上传图片文件（jpg/jpeg/png/gif/bmp/webp）");
        }

        // 4. v1.8.72 / P1-4：扩展名白名单不能证明内容是真图片，落盘前校验文件头。
        try (InputStream raw = mf.getInputStream()) {
            byte[] head = new byte[12];
            // InputStream.read(byte[]) 允许短读；必须循环读满 12 字节，
            // 否则合法图片在分片输入流（MockMultipartFile / 网络流）上会被误判。
            int len = 0;
            while (len < head.length) {
                int n = raw.read(head, len, head.length - len);
                if (n < 0) {
                    break;
                }
                len += n;
            }
            if (!isImageMagicValid(head, len, ext)) {
                throw new BusinessException("文件内容与图片扩展名不符，请上传真实的图片文件");
            }
        } catch (IOException e) {
            log.error("读取上传文件头失败: {}", oldName, e);
            throw new BusinessException("文件读取失败，请重试");
        }

        // 5. 根据旧的文件名生成新的文件名
        String newName = AppFileUtils.createNewFileName(oldName);
        // 4. 得到当前日期的字符串
        String dirName = DateUtil.format(new Date(), "yyyy-MM-dd");
        // 5. 构造文件夹
        File dirFile = new File(AppFileUtils.UPLOAD_PATH, dirName);
        // 6. 判断当前文件夹是否存在
        if (!dirFile.exists()) {
            // 如果不存在则创建新文件夹
            dirFile.mkdirs();
        }
        // 7. 构造文件对象
        File file = new File(dirFile, newName + "_temp");
        // 8. 把 mf 里面的图片信息写入 file
        try {
            mf.transferTo(file);
        } catch (IllegalStateException | IOException e) {
            log.error("文件上传失败: {}", oldName, e);
            throw new BusinessException("文件上传失败，请重试");
        }
        Map<String, Object> map = new HashMap<>();
        map.put("path", dirName + "/" + newName + "_temp");
        return map;
    }

    /**
     * 图片文件头校验（v1.8.72 / P1-4）。
     *
     * <p>与 Excel 魔数校验同一思路：白名单后缀只能过滤“名字”，不能过滤“内容”。
     * 这里只做格式识别，不尝试解码完整图片，避免在上传阶段引入图像库。
     */
    static boolean isImageMagicValid(byte[] head, int len, String ext) {
        if (head == null || ext == null) {
            return false;
        }
        return switch (ext.toLowerCase()) {
            case ".jpg", ".jpeg" -> len >= 3
                    && (head[0] & 0xff) == 0xff && (head[1] & 0xff) == 0xd8 && (head[2] & 0xff) == 0xff;
            case ".png" -> len >= 8
                    && (head[0] & 0xff) == 0x89 && head[1] == 0x50 && head[2] == 0x4e && head[3] == 0x47
                    && head[4] == 0x0d && head[5] == 0x0a && head[6] == 0x1a && head[7] == 0x0a;
            case ".gif" -> len >= 6
                    && ((head[0] == 'G' && head[1] == 'I' && head[2] == 'F' && head[3] == '8'
                         && (head[4] == '7' || head[4] == '9') && head[5] == 'a'));
            case ".bmp" -> len >= 2 && head[0] == 'B' && head[1] == 'M';
            case ".webp" -> len >= 12
                    && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                    && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P';
            default -> false;
        };
    }

    /**
     * 图片下载。禁止路径遍历攻击。
     */
    @RequestMapping("showImageByPath")
    public ResponseEntity<Object> showImageByPath(String path) {
        // 路径遍历防护：禁止包含 .. 或反斜杠，且只允许年月日/文件名 格式
        if (path == null
                || path.contains("..")
                || path.contains("\\")
                || path.contains("//")
                || path.startsWith("/")
                || path.startsWith("\\")) {
            throw new BusinessException("非法的文件路径");
        }
        // 仅允许 yyyy-MM-dd/uuid_temp 格式（至少有两段）
        String[] seg = path.split("/");
        if (seg.length < 2 || seg.length > 3) {
            throw new BusinessException("非法的文件路径格式");
        }
        return AppFileUtils.createResponseEntity(path);
    }

    /** 允许解析的 Excel 后缀 */
    private static final Set<String> EXCEL_EXTENSIONS = Set.of(".xlsx", ".xls");

    /**
     * ERR-02（v1.8.51）：按文件头魔数校验 Excel 真实格式，防止「改后缀」绕过白名单。
     *
     * <p>仅验后缀是不够的 —— 把一个可执行文件/脚本改名为 .xlsx 后，
     * POI 解析时可能读入任意字节；这里在交给 {@code ExcelUtil.getReader} 之前先看文件头：
     * <ul>
     *   <li>.xlsx = ZIP 容器，头 4 字节为 {@code 50 4B 03 04}；</li>
     *   <li>.xls = OLE2 复合文档，头 8 字节为 {@code D0 CF 11 E0 A1 B1 1A E1}。</li>
     * </ul>
     * 取到头后再用 {@link PushbackInputStream#unread(byte[], int, int)} 归还，
     * 不破坏后续 POI 读取。包级可见以便单测直接驱动。
     */
    static boolean isExcelMagicValid(byte[] head, int len, String ext) {
        if (head == null || ext == null) {
            return false;
        }
        byte[] expected = ".xls".equals(ext) ? XLS_MAGIC : XLSX_MAGIC;
        if (len < expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (head[i] != expected[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * 通用 Excel 解析（导入预览）：上传 xlsx/xls，返回行列数据供前端预览/编辑。
     * 支持业务模板：provider(供应商)、goods(商品)。
     * 返回结构：{code:0, data:{headers:[...], rows:[[...],...]}}，
     * rows 为去除表头后的数据行（每行 cell 用字符串统一表示，便于前端编辑后回传）。
     * @param mode 模板类型 provider|goods
     */
    @RequestMapping("parseExcel")
    public DataGridView parseExcel(MultipartFile file, String mode) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("请选择要解析的 Excel 文件");
        }
        String name = file.getOriginalFilename();
        String ext = "";
        if (name != null) {
            int dot = name.lastIndexOf('.');
            if (dot >= 0) ext = name.substring(dot).toLowerCase();
        }
        if (!EXCEL_EXTENSIONS.contains(ext)) {
            throw new BusinessException("仅支持 .xlsx / .xls 格式的 Excel 文件");
        }
        // 表头定义（与模板一致）
        List<String> headers;
        if ("goods".equals(mode)) {
            headers = Arrays.asList("备品备件名称", "产品编码", "分类名称", "供应商名称", "单价", "库存", "单位", "规格型号");
        } else {
            headers = Arrays.asList("供应商名称", "联系人", "电话", "地址", "邮箱", "传真", "邮编");
        }

        // ERR-02：先做文件大小 + 魔数校验，再交给 POI（防止改后缀 / 超大文件 OOM）
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new BusinessException("Excel 文件不能超过 " + (MAX_FILE_SIZE / 1024 / 1024) + "MB");
        }
        try (InputStream raw = file.getInputStream()) {
            PushbackInputStream in = new PushbackInputStream(raw, 8);
            byte[] head = new byte[8];
            int headLen = in.read(head);
            if (headLen > 0) {
                in.unread(head, 0, headLen);
            }
            if (!isExcelMagicValid(head, headLen, ext)) {
                throw new BusinessException("文件内容与扩展名不符，请上传真实的 .xlsx / .xls 文件");
            }
            try (ExcelReader reader = ExcelUtil.getReader(in)) {
                // ERR-02：读全量前先判行数上限（reader.read() 会把整表读入内存）
                if (reader.getRowCount() > MAX_EXCEL_ROWS) {
                    throw new BusinessException("Excel 行数超过上限 " + MAX_EXCEL_ROWS
                            + " 行，请拆分后再导入");
                }
                // 第一行为表头
                List<List<Object>> all = reader.read();
                if (all == null || all.isEmpty()) {
                    throw new BusinessException("Excel 文件为空，没有可导入的数据");
                }
                // 兜底：getRowCount 在部分驱动/流式实现下可能低估
                if (all.size() > MAX_EXCEL_ROWS) {
                    throw new BusinessException("Excel 行数超过上限 " + MAX_EXCEL_ROWS
                            + " 行，请拆分后再导入");
                }
                List<Object> headRow = all.get(0);
                // 校验表头
                List<String> missing = new ArrayList<>();
                for (int i = 0; i < headers.size(); i++) {
                    String expected = headers.get(i);
                    String actual = headRow != null && i < headRow.size()
                            ? String.valueOf(headRow.get(i)).trim() : "";
                    if (!expected.equals(actual)) {
                        missing.add("第" + (i + 1) + "列应为【" + expected + "】，实际为【" + actual + "】");
                    }
                }
                if (!missing.isEmpty()) {
                    throw new BusinessException("表头与模板不匹配：请先下载模板，保持表头一致。问题："
                            + String.join("；", missing));
                }
                // 解析数据行（统一转字符串，去除首尾空白；空行跳过）
                List<List<String>> rows = new ArrayList<>();
                for (int i = 1; i < all.size(); i++) {
                    List<Object> r = all.get(i);
                    if (r == null || r.isEmpty()) continue;
                    List<String> row = new ArrayList<>();
                    boolean allBlank = true;
                    for (Object cell : r) {
                        String s = cell == null ? "" : String.valueOf(cell).trim();
                        row.add(s);
                        if (!s.isEmpty()) allBlank = false;
                    }
                    if (allBlank) continue;
                    rows.add(row);
                }
                Map<String, Object> data = new HashMap<>();
                data.put("headers", headers);
                data.put("rows", rows);
                return new DataGridView((long) rows.size(), data);
            }
        }
        // v1.8.70 / P1-1：原先这里 catch (Exception) 后转成
        //   BusinessException("Excel 解析失败：" + e.getMessage()) —— 既把 POI/IO 的内部消息
        //   直接回显给用户（信息泄露），又让全局异常处理器拿不到 URI 与操作人。
        //   现改为直接抛出：POI/IO 故障由 GlobalExceptionHandler 兜底翻译并记录完整上下文，
        //   上面各步的可读业务提示（BusinessException）保持不变。
    }

}
