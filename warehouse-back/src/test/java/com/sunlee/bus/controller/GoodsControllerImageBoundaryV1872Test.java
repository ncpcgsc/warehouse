package com.sunlee.bus.controller;

import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.PostMapping;

import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.72 / P0-1 + P1-1：商品删除不得信任客户端图片路径，Controller 不得直接操作磁盘。
 */
class GoodsControllerImageBoundaryV1872Test {

    @Test
    void deleteGoods_acceptsOnlyId_andDoesNotTrustClientPath() throws Exception {
        assertNotNull(GoodsController.class.getMethod("deleteGoods", Integer.class),
                "删除接口只能接收商品 id，图片路径必须由服务端从数据库读取");
    }

    @Test
    void controllerMustNotRenameOrDeleteFilesDirectly() throws Exception {
        String src = Files.readString(Paths.get(
                "src/main/java/com/sunlee/bus/controller/GoodsController.java"));
        // C1 加固：剥离注释（历史写法写在注释里不应误报）+ 活性断言（先证明真的读到源码，防恒真假绿）
        String code = src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
        assertTrue(code.contains("class GoodsController"), "活性断言：未读到 GoodsController 源码，禁止恒真通过");
        assertFalse(code.contains("AppFileUtils.renameFile"), "图片重命名必须下沉到 Service");
        assertFalse(code.contains("AppFileUtils.removeFileByPath"), "图片删除必须下沉到 Service");
    }
}
