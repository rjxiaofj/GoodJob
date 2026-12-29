// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.application.controller;

import com.goodjob.application.entity.CookieEntity;
import com.goodjob.application.entity.LiepinConfigEntity;
import com.goodjob.application.entity.LiepinOptionEntity;
import com.goodjob.application.service.CookieService;
import com.goodjob.application.service.LiepinService;
import com.goodjob.worker.dto.JobProgressMessage;
import com.goodjob.worker.manager.PlaywrightManager;
import com.goodjob.worker.service.LiepinJobService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 猎聘控制器
 * 提供猎聘自动投递功能的REST API接口
 */
@RestController
@RequestMapping("/api/liepin")
@CrossOrigin(origins = "*")
public class LiepinController {

    private static final Logger log = LoggerFactory.getLogger(LiepinController.class);

    @Autowired
    private LiepinJobService liepinJobService;

    @Autowired
    private PlaywrightManager playwrightManager;

    @Autowired
    private CookieService cookieService;

    @Autowired
    private LiepinService liepinService;

    /** 猎聘投递进度 SSE 订阅列表 */
    private final List<SseEmitter> progressEmitters = new CopyOnWriteArrayList<>();

    /**
     * 订阅猎聘投递实时进度与错误提示（SSE）
     */
    @GetMapping(value = "/progress", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamProgress() {
        SseEmitter emitter = new SseEmitter(0L);
        progressEmitters.add(emitter);
        emitter.onCompletion(() -> progressEmitters.remove(emitter));
        emitter.onTimeout(() -> progressEmitters.remove(emitter));
        emitter.onError(e -> progressEmitters.remove(emitter));
        try {
            emitter.send(SseEmitter.event().name("connected").data(Map.of(
                    "platform", "liepin",
                    "isRunning", liepinJobService.isRunning()
            )));
        } catch (Exception e) {
            progressEmitters.remove(emitter);
        }
        return emitter;
    }

    /** 向所有已连接的猎聘进度订阅端推送消息 */
    private void broadcastProgress(JobProgressMessage progressMessage) {
        if (progressMessage == null || progressEmitters.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : progressEmitters) {
            try {
                emitter.send(SseEmitter.event().name("progress").data(progressMessage));
            } catch (IOException | IllegalStateException e) {
                // 浏览器刷新/关闭页面导致旧连接断开，属于正常现象，静默移除即可，
                // 避免每次推送都往控制台刷堆栈
                progressEmitters.remove(emitter);
                log.debug("猎聘进度SSE连接已断开，移除订阅端: {}", e.getMessage());
            } catch (Exception e) {
                // 其他异常同样视为连接不可用，移除订阅端防止反复失败
                progressEmitters.remove(emitter);
                log.debug("猎聘进度SSE推送失败，移除订阅端: {}", e.getMessage());
            }
        }
    }

    /**
     * 检查登录状态
     * @return 登录状态信息
     */
    @GetMapping("/login-status")
    public ResponseEntity<Map<String, Object>> checkLoginStatus() {
        Map<String, Object> response = new HashMap<>();

        try {
            boolean isLoggedIn = playwrightManager.isLoggedIn("liepin");
            response.put("success", true);
            response.put("isLoggedIn", isLoggedIn);
            response.put("message", isLoggedIn ? "已登录" : "未登录");

            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("检查猎聘登录状态失败", e);
            response.put("success", false);
            response.put("message", "检查登录状态失败: " + e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }

    /**
     * 启动猎聘自动投递任务
     * @return 响应结果
     */
    @PostMapping("/start")
    public ResponseEntity<Map<String, Object>> startLiepinJob() {
        Map<String, Object> response = new HashMap<>();

        try {
            // 未登录则不允许启动
            if (!playwrightManager.isLoggedIn("liepin")) {
                response.put("success", false);
                response.put("message", "请先登录猎聘");
                response.put("status", "not_logged_in");
                return ResponseEntity.badRequest().body(response);
            }

            // 检查是否已有任务在运行
            if (liepinJobService.isRunning()) {
                response.put("success", false);
                response.put("message", "猎聘任务已在运行中，请等待当前任务完成");
                response.put("status", "running");
                return ResponseEntity.badRequest().body(response);
            }

            // 异步启动新任务并推送进度到前端
            CompletableFuture.runAsync(() -> {
                liepinJobService.executeDelivery(progressMessage -> {
                    log.info("[{}] {}", progressMessage.getPlatform(), progressMessage.getMessage());
                    broadcastProgress(progressMessage);
                });
            });

            response.put("success", true);
            response.put("message", "猎聘任务启动成功");
            response.put("status", "started");

            log.info("通过API启动猎聘任务成功");
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("启动猎聘任务失败", e);
            response.put("success", false);
            response.put("message", "启动猎聘任务失败: " + e.getMessage());
            response.put("error", e.getClass().getSimpleName());
            return ResponseEntity.internalServerError().body(response);
        }
    }

    /**
     * 停止猎聘任务
     * @return 响应结果
     */
    @PostMapping("/stop")
    public ResponseEntity<Map<String, Object>> stopLiepinJob() {
        Map<String, Object> response = new HashMap<>();

        try {
            boolean wasRunning = liepinJobService.isRunning();
            // 无论任务是否刚结束，都调用一次停止接口，保证停止标志与监控状态被正确处理
            liepinJobService.stopDelivery();

            // 停止接口始终返回 200，避免任务刚结束时前端收到 400 报错
            response.put("success", true);
            response.put("isRunning", false);
            response.put("message", wasRunning ? "猎聘任务停止请求已发送" : "没有正在运行的猎聘任务，状态已同步");

            log.info("通过API停止猎聘任务（wasRunning={}）", wasRunning);
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("停止猎聘任务失败", e);
            // 即便出现异常也返回 200，仅通过 success=false 告知前端，避免界面卡在停止中
            response.put("success", false);
            response.put("isRunning", false);
            response.put("message", "停止猎聘任务失败: " + e.getMessage());
            return ResponseEntity.ok(response);
        }
    }

    /**
     * 获取当前运行状态
     * @return 当前状态信息
     */
    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> getCurrentStatus() {
        Map<String, Object> response = new HashMap<>();

        try {
            Map<String, Object> status = liepinJobService.getStatus();
            response.put("success", true);
            response.putAll(status);
            response.put("timestamp", System.currentTimeMillis());

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("获取猎聘当前状态失败", e);
            response.put("success", false);
            response.put("message", "获取状态失败: " + e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }

    /**
     * 健康检查接口
     * @return 服务状态
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> healthCheck() {
        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        response.put("service", "LiepinController");
        response.put("status", "healthy");
        response.put("timestamp", System.currentTimeMillis());

        return ResponseEntity.ok(response);
    }

    // ==================== 配置管理（合并） ====================

    /** 获取所有猎聘配置信息（包括选项） */
    @GetMapping("/config")
    public Map<String, Object> getAllLiepinConfig() {
        Map<String, Object> result = new HashMap<>();
        LiepinConfigEntity config = liepinService.getFirstConfig();
        if (config == null) config = new LiepinConfigEntity();
        Map<String, java.util.List<LiepinOptionEntity>> options = new HashMap<>();
        options.put("city", liepinService.getOptionsByType("city"));
        result.put("config", config);
        result.put("options", options);
        return result;
    }

    /** 更新猎聘配置 */
    @PutMapping("/config")
    public LiepinConfigEntity updateConfig(@RequestBody LiepinConfigEntity config) {
        if (config.getCity() != null && !config.getCity().isEmpty()) {
            String cityName = liepinService.normalizeCityToName(config.getCity());
            config.setCity(cityName);
        }
        if (config.getId() != null) {
            return liepinService.updateConfig(config);
        }
        return liepinService.saveOrUpdateFirstSelective(config);
    }

    /** 获取指定类型的选项列表 */
    @GetMapping("/config/options/{type}")
    public java.util.List<LiepinOptionEntity> getOptionsByType(@PathVariable String type) {
        return liepinService.getOptionsByType(type);
    }

    // ==================== 投递分析（合并） ====================

    /** 投递分析统计与图表 */
    @GetMapping("/stats")
    public LiepinService.StatsResponse getStats(
            @RequestParam(value = "statuses", required = false) String statuses,
            @RequestParam(value = "location", required = false) String location,
            @RequestParam(value = "experience", required = false) String experience,
            @RequestParam(value = "degree", required = false) String degree,
            @RequestParam(value = "minK", required = false) Double minK,
            @RequestParam(value = "maxK", required = false) Double maxK,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "startTime", required = false) String startTime,
            @RequestParam(value = "endTime", required = false) String endTime
    ) {
        java.util.List<String> statusList = null;
        if (statuses != null && !statuses.trim().isEmpty()) {
            statusList = java.util.Arrays.stream(statuses.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .collect(java.util.stream.Collectors.toList());
        }
        return liepinService.getLiepinStats(statusList, location, experience, degree, minK, maxK, keyword, startTime, endTime);
    }

    /** 岗位列表（分页 + 筛选） */
    @GetMapping("/list")
    public LiepinService.PagedResult list(
            @RequestParam(value = "statuses", required = false) String statuses,
            @RequestParam(value = "location", required = false) String location,
            @RequestParam(value = "experience", required = false) String experience,
            @RequestParam(value = "degree", required = false) String degree,
            @RequestParam(value = "minK", required = false) Double minK,
            @RequestParam(value = "maxK", required = false) Double maxK,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "startTime", required = false) String startTime,
            @RequestParam(value = "endTime", required = false) String endTime,
            @RequestParam(value = "page", required = false, defaultValue = "1") Integer page,
            @RequestParam(value = "size", required = false, defaultValue = "20") Integer size
    ) {
        java.util.List<String> statusList = null;
        if (statuses != null && !statuses.trim().isEmpty()) {
            statusList = java.util.Arrays.stream(statuses.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .collect(java.util.stream.Collectors.toList());
        }
        return liepinService.listLiepinJobs(statusList, location, experience, degree, minK, maxK, keyword, page, size, startTime, endTime);
    }

    /**
     * 调试接口：读取数据库中的猎聘 Cookie 记录
     */
    @GetMapping("/cookie")
    public ResponseEntity<Map<String, Object>> getLiepinCookieRecord() {
        Map<String, Object> response = new HashMap<>();
        try {
            CookieEntity cookie = cookieService.getCookieByPlatform("liepin");
            Map<String, Object> data = new HashMap<>();
            if (cookie != null) {
                data.put("platform", cookie.getPlatform());
                data.put("cookie_value", cookie.getCookieValue());
                data.put("remark", cookie.getRemark());
                data.put("created_at", cookie.getCreatedAt());
                data.put("updated_at", cookie.getUpdatedAt());
            } else {
                data.put("platform", "liepin");
                data.put("cookie_value", null);
                data.put("message", "未找到猎聘Cookie记录");
            }
            response.put("success", true);
            response.put("data", data);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            response.put("success", false);
            response.put("message", "读取Cookie记录失败: " + e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }

    /**
     * 退出登录：清空数据库Cookie并清理运行中的上下文Cookie
     */
    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logoutLiepin() {
        Map<String, Object> response = new HashMap<>();
        try {
            // 更新登录状态为未登录并触发SSE通知
            playwrightManager.setLoginStatus("liepin", false);

            // 清空数据库中猎聘平台的所有 Cookie 值
            cookieService.clearCookieByPlatform("liepin", "manual logout");

            // 清理运行中的上下文Cookie
            try {
                playwrightManager.clearLiepinCookies();
            } catch (Exception e) {
                log.warn("清理猎聘上下文Cookie时发生异常，但不影响退出流程: {}", e.getMessage());
            }

            response.put("success", true);
            response.put("message", "猎聘已退出登录，数据库Cookie和上下文Cookie均已清理");
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("猎聘退出登录失败", e);
            response.put("success", false);
            response.put("message", "退出登录失败: " + e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }

    /**
     * 调试接口：主动保存当前上下文中的猎聘 Cookie 到数据库
     */
    @PostMapping("/save-cookie")
    public ResponseEntity<Map<String, Object>> saveLiepinCookie() {
        Map<String, Object> response = new HashMap<>();
        try {
            playwrightManager.saveLiepinCookiesToDb("manual save");
            response.put("success", true);
            response.put("message", "已主动保存猎聘Cookie到数据库");
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            response.put("success", false);
            response.put("message", "保存猎聘Cookie失败: " + e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }
}
