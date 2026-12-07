package com.sunlee.sys.common;


import lombok.extern.slf4j.Slf4j;
import cn.hutool.core.util.IdUtil;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * @Author: sunlee
 * @Date: 2026/04/10 23:44
 */
@Slf4j
public class AppFileUtils {

    /**
     * 文件上传的保存路径  默认值
     */
    public static String UPLOAD_PATH = "G:/upload/";

    static {
        //通过反射的方式，读取配置文件的存储地址
        // try-with-resources 保证流一定关闭（原实现未关闭，静态块每次启动泄漏一个文件句柄）；
        // getResourceAsStream 在文件缺失时返回 null，直接 load(null) 会抛 NPE 并导致
        // ExceptionInInitializerError（静态初始化失败）→ 应用起不来，故先判空再用默认值。
        Properties properties = new Properties();
        try (InputStream stream = AppFileUtils.class.getClassLoader().getResourceAsStream("file.properties")) {
            if (stream != null) {
                properties.load(stream);
            } else {
                log.warn("未找到 file.properties，上传路径使用默认值: {}", UPLOAD_PATH);
            }
        } catch (IOException e) {
            log.warn("加载 file.properties 失败，上传路径使用默认值: {}，原因: {}", UPLOAD_PATH, e.getMessage());
        }
        String property = properties.getProperty("filepath");
        if (null != property && !property.trim().isEmpty()) {
            UPLOAD_PATH = property.trim();
        }
    }

    /**
     * 把用户/数据库中的相对路径解析为上传目录内的文件。
     *
     * <p>v1.8.72 / P0-1：所有落盘文件操作必须经过此方法，禁止直接
     * {@code new File(UPLOAD_PATH, path)} 后删除/重命名，否则 {@code ../db.password}
     * 之类的路径可越出上传目录。
     */
    public static File resolveSafeFile(String relativePath) {
        if (relativePath == null || relativePath.trim().isEmpty()) {
            return null;
        }
        String normalized = relativePath.replace('\\', '/');
        if (normalized.startsWith("/") || normalized.contains("//") || normalized.contains("..")) {
            throw new IllegalArgumentException("非法的文件路径");
        }
        Path root = Paths.get(UPLOAD_PATH).toAbsolutePath().normalize();
        Path candidate = root.resolve(normalized).normalize();
        if (!candidate.startsWith(root)) {
            throw new IllegalArgumentException("非法的文件路径");
        }
        return candidate.toFile();
    }

    /** 静态资源图片（/images/...）不属于上传目录，不能作为上传文件删除。 */
    public static boolean isStaticImagePath(String path) {
        return path != null && path.startsWith("/images/");
    }

    /**
     * 根据文件老名字得到新名字
     *
     * @param oldName 文件老名字
     * @return 新名字由32位随机数加图片后缀组成
     */
    public static String createNewFileName(String oldName) {
        // 边界防护：文件名为 null / 空时直接返回 UUID，避免 NPE
        if (oldName == null || oldName.isEmpty()) {
            return IdUtil.simpleUUID().toUpperCase();
        }
        int dotIndex = oldName.lastIndexOf('.');
        // 无扩展名（lastIndexOf 返回 -1）或以点结尾时，不追加后缀，
        // 避免 substring(-1) 触发 StringIndexOutOfBoundsException
        String stuff = (dotIndex >= 0 && dotIndex < oldName.length() - 1) ? oldName.substring(dotIndex) : "";
        //将UUID与文件名后缀进行拼接，生成新的文件名  生成的UUID为32位
        return IdUtil.simpleUUID().toUpperCase() + stuff;
    }

    /**
     * 文件下载 / 图片回显。
     *
     * <p>v1.8.51 / ERR-03：原实现用 {@code FileUtil.readBytes(file)} 把整个文件读进
     * {@code byte[]} 再一次性写出，峰值堆内存与文件大小成正比。改为
     * {@link FileSystemResource} 交给 Spring 的 ResourceHttpMessageConverter
     * <b>流式</b>写出，内存占用恒定；响应仍为 {@code ResponseEntity<Object>}，
     * 调用方契约不变。
     *
     * @param path 相对 UPLOAD_PATH 的文件名
     * @return 200 + 文件流；文件不存在返回 {@code null} 由调用方处理
     */
    public static ResponseEntity<Object> createResponseEntity(String path) {
        // 边界防护：path 为 null/空时 new File(父, 子) 与 getContentType 都会 NPE，
        // 且下载接口对非法路径应返回明确错误而非 500 空体。
        if (path == null || path.trim().isEmpty()) {
            log.warn("下载文件路径为空");
            return new ResponseEntity<Object>("文件路径不能为空", HttpStatus.BAD_REQUEST);
        }
        File file;
        try {
            file = resolveSafeFile(path);
        } catch (IllegalArgumentException e) {
            return new ResponseEntity<Object>("非法的文件路径", HttpStatus.BAD_REQUEST);
        }
        if (file == null || !file.exists() || !file.isFile()) {
            return null;
        }
        HttpHeaders header = new HttpHeaders();
        //根据文件扩展名设置正确的Content-Type
        header.setContentType(MediaType.parseMediaType(getContentType(path)));
        header.setContentLength(file.length());
        return new ResponseEntity<Object>(new FileSystemResource(file), header, HttpStatus.OK);
    }

    /**
     * 根据文件扩展名获取Content-Type
     */
    private static String getContentType(String path) {
        String lower = path.toLowerCase();
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".bmp")) return "image/bmp";
        if (lower.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }

    /**
     * 更该图片的名字 去掉_temp
     *
     * @param goodsImg
     * @return
     */
    public static String renameFile(String goodsImg) {
        // 边界防护：图片名为 null / 空时直接返回，避免构造 File 或调用 replace 时 NPE
        if (goodsImg == null || goodsImg.isEmpty()) {
            return goodsImg;
        }
        if (isStaticImagePath(goodsImg)) {
            return goodsImg;
        }
        File file;
        try {
            file = resolveSafeFile(goodsImg);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("非法的文件路径", e);
        }
        String replace = goodsImg.replace("_temp", "");
        if (file != null && file.exists()) {
            File target;
            try {
                target = resolveSafeFile(replace);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("非法的文件路径", e);
            }
            // v1.8.51 / ERR-03：renameTo 失败只返回 false、不抛异常，原实现静默吞掉，
            // 调用方拿到「新名字」却指向一个并不存在的文件 → 图片 404 且无从排查。
            // 显式校验结果：失败时保留原名并记 ERROR。
            if (!file.renameTo(target)) {
                log.error("图片重命名失败，保留原文件名: {} -> {}", goodsImg, replace);
                return goodsImg;
            }
        }
        return replace;
    }

    /**
     * 根据老路径删除图片
     *
     * @param oldPath
     */
    public static void removeFileByPath(String oldPath) {
        if (oldPath == null || oldPath.isEmpty() || isStaticImagePath(oldPath)) {
            return;
        }
        // v1.8.72 / P0-1：删除文件必须走路径边界校验，禁止 ../ 越出上传目录。
        try {
            File file = resolveSafeFile(oldPath);
            if (file != null && file.exists() && !Files.deleteIfExists(file.toPath())) {
                log.warn("图片删除失败: {}", oldPath);
            }
        } catch (IllegalArgumentException e) {
            log.warn("拒绝删除上传目录之外的文件: {}", oldPath);
        } catch (IOException e) {
            log.error("图片删除失败: {}", oldPath, e);
        }
    }


}
