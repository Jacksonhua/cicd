package com.local.cicd.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 前端 BrowserRouter 的深链接回退。
 * 只列前端真实存在的前缀，避免误吞 /api 或 actuator 路径。
 */
@Controller
public class SpaForwardController {

    @GetMapping({"/", "/projects", "/projects/**", "/settings"})
    public String index() {
        return "forward:/index.html";
    }
}
