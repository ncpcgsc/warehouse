package com.sunlee.sys.controller;

import com.sunlee.sys.vo.UserVo;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * v1.8.72 / P1-2：登录/登出必须只接受 POST，当前用户查询只接受 GET。
 */
class LoginHttpMethodV1872Test {

    @Test
    void loginMustBePost() throws Exception {
        assertNotNull(LoginController.class.getMethod("login", UserVo.class).getAnnotation(PostMapping.class),
                "登录必须只接受 POST，避免口令进入 URL 查询串");
    }

    @Test
    void logoutMustBePost() throws Exception {
        assertNotNull(LoginController.class.getMethod("logout").getAnnotation(PostMapping.class),
                "退出登录必须只接受 POST");
    }

    @Test
    void currentUserMustBeGet() throws Exception {
        assertNotNull(LoginController.class.getMethod("currentUser").getAnnotation(GetMapping.class),
                "当前用户查询应明确为 GET");
    }
}
