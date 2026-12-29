// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.application.controller;

import com.goodjob.application.entity.AiEntity;
import com.goodjob.application.service.AiProviderService;
import com.goodjob.application.service.AiProviderService.AiProviderProfile;
import com.goodjob.application.service.AiProviderService.AiProviderTestResult;
import com.goodjob.application.service.AiService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * AI配置控制器
 * 提供AI配置管理、多厂商配置卡片与连通性测试的REST API接口
 */
@RestController
@RequestMapping("/api/ai")
@CrossOrigin(origins = "*")
@Slf4j
public class AiConfigController {


    @Autowired
    private AiService aiService;

    @Autowired
    private AiProviderService aiProviderService;

    /**
     * 获取AI配置
     * @return AI配置信息
     */
    @GetMapping("/config")
    public ResponseEntity<Map<String, Object>> getAiConfig() {
        Map<String, Object> response = new HashMap<>();

        try {
            AiEntity aiEntity = aiService.getAiConfig();

            response.put("success", true);
            response.put("data", aiEntity);
            response.put("message", "获取AI配置成功");

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("获取AI配置失败", e);
            response.put("success", false);
            response.put("message", "获取AI配置失败: " + e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }

    /**
     * 保存或更新AI配置
     * @param requestBody 请求体包含introduce和prompt
     * @return 保存结果
     */
    @PostMapping("/config")
    public ResponseEntity<Map<String, Object>> saveAiConfig(@RequestBody Map<String, String> requestBody) {
        Map<String, Object> response = new HashMap<>();

        try {
            String introduce = requestBody.get("introduce");
            String prompt = requestBody.get("prompt");

            if (introduce == null || prompt == null) {
                response.put("success", false);
                response.put("message", "参数不完整，introduce和prompt不能为空");
                return ResponseEntity.badRequest().body(response);
            }

            AiEntity aiEntity = aiService.saveOrUpdateAiConfig(introduce, prompt);

            response.put("success", true);
            response.put("data", aiEntity);
            response.put("message", "保存AI配置成功");

            log.info("保存AI配置成功，ID: {}", aiEntity.getId());
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("保存AI配置失败", e);
            response.put("success", false);
            response.put("message", "保存AI配置失败: " + e.getMessage());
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
        response.put("service", "AiConfigController");
        response.put("status", "healthy");
        response.put("timestamp", System.currentTimeMillis());

        return ResponseEntity.ok(response);
    }

    /**
     * AI 文本生成测试接口（GET）
     * 示例：/api/ai/chat?content=你好，帮我写一句简洁的问候语
     */
    @GetMapping("/chat")
    public ResponseEntity<Map<String, Object>> chat(@RequestParam(name = "content") String content) {
        Map<String, Object> response = new HashMap<>();
        try {
            if (content == null || content.trim().isEmpty()) {
                response.put("success", false);
                response.put("message", "content 参数不能为空");
                return ResponseEntity.badRequest().body(response);
            }

            String reply = aiService.sendRequest(content.trim());
            response.put("success", true);
            response.put("data", reply);
            response.put("message", "AI 请求成功");
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("AI 请求失败", e);
            response.put("success", false);
            response.put("message", e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }

    // ==================== 多厂商 AI 配置卡片接口 ====================

    /**
     * 获取全部 AI 厂商配置卡片及当前激活 ID。
     *
     * @return AiProvidersPayload
     */
    @GetMapping("/providers")
    public ResponseEntity<Map<String, Object>> listProviders() {
        try {
            return ok(aiProviderService.listProviders(), "获取AI厂商配置成功");
        } catch (Exception e) {
            log.error("获取AI厂商配置失败", e);
            return error("获取AI厂商配置失败: " + e.getMessage());
        }
    }

    /**
     * 新建或保存厂商配置卡片。
     * 请求体：{ id?, name, vendor, baseUrl, apiKey, model, activate? }
     *
     * @param body 请求体
     * @return 最新的厂商卡片列表与激活 ID
     */
    @PostMapping("/providers")
    public ResponseEntity<Map<String, Object>> saveProvider(@RequestBody(required = false) Map<String, Object> body) {
        try {
            AiProviderProfile profile = toProfile(body);
            boolean activate = readBoolean(body, "activate");
            return ok(aiProviderService.saveProvider(profile, activate), "保存AI厂商配置成功");
        } catch (IllegalArgumentException e) {
            log.warn("保存AI厂商配置参数错误: {}", e.getMessage());
            return badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("保存AI厂商配置失败", e);
            return error("保存AI厂商配置失败: " + e.getMessage());
        }
    }

    /**
     * 更新指定 ID 的厂商配置卡片。
     * 请求体：{ name, vendor, baseUrl, apiKey, model, activate? }
     *
     * @param id   卡片 ID
     * @param body 请求体
     * @return 最新的厂商卡片列表与激活 ID
     */
    @PutMapping("/providers/{id}")
    public ResponseEntity<Map<String, Object>> updateProvider(
            @PathVariable("id") String id,
            @RequestBody(required = false) Map<String, Object> body) {
        try {
            AiProviderProfile profile = toProfile(body);
            boolean activate = readBoolean(body, "activate");
            return ok(aiProviderService.updateProvider(id, profile, activate), "更新AI厂商配置成功");
        } catch (IllegalArgumentException e) {
            log.warn("更新AI厂商配置参数错误: {}", e.getMessage());
            return badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("更新AI厂商配置失败", e);
            return error("更新AI厂商配置失败: " + e.getMessage());
        }
    }

    /**
     * 将指定 ID 的厂商卡片设为当前激活厂商。
     *
     * @param id 卡片 ID
     * @return 最新的厂商卡片列表与激活 ID
     */
    @PostMapping("/providers/{id}/activate")
    public ResponseEntity<Map<String, Object>> activateProvider(@PathVariable("id") String id) {
        try {
            return ok(aiProviderService.activateProvider(id), "已切换当前AI厂商");
        } catch (IllegalArgumentException e) {
            log.warn("激活AI厂商配置参数错误: {}", e.getMessage());
            return badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("激活AI厂商配置失败", e);
            return error("激活AI厂商配置失败: " + e.getMessage());
        }
    }

    /**
     * 删除指定 ID 的厂商卡片。
     *
     * @param id 卡片 ID
     * @return 最新的厂商卡片列表与激活 ID
     */
    @DeleteMapping("/providers/{id}")
    public ResponseEntity<Map<String, Object>> deleteProvider(@PathVariable("id") String id) {
        try {
            return ok(aiProviderService.deleteProvider(id), "删除AI厂商配置成功");
        } catch (IllegalArgumentException e) {
            log.warn("删除AI厂商配置参数错误: {}", e.getMessage());
            return badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("删除AI厂商配置失败", e);
            return error("删除AI厂商配置失败: " + e.getMessage());
        }
    }

    /**
     * 测试指定厂商配置的连通性（不会修改当前激活配置）。
     * 请求体：{ id?, baseUrl, apiKey, model, prompt? }
     *
     * @param body 请求体
     * @return 测试结果（success、latencyMs、reply、message）
     */
    @PostMapping("/providers/test")
    public ResponseEntity<Map<String, Object>> testProvider(@RequestBody(required = false) Map<String, Object> body) {
        try {
            AiProviderProfile profile = toProfile(body);
            AiProviderTestResult result = aiProviderService.testProvider(profile);
            String message = result.isSuccess() ? "AI厂商连通性测试成功" : "AI厂商连通性测试失败";
            return ok(result, message);
        } catch (IllegalArgumentException e) {
            log.warn("测试AI厂商连通性参数错误: {}", e.getMessage());
            return badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("测试AI厂商连通性失败", e);
            return error("测试AI厂商连通性失败: " + e.getMessage());
        }
    }

    // ==================== 内部辅助方法 ====================

    /**
     * 构建成功响应。
     */
    private ResponseEntity<Map<String, Object>> ok(Object data, String message) {
        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        response.put("data", data);
        response.put("message", message);
        return ResponseEntity.ok(response);
    }

    /**
     * 构建参数校验失败（400）响应。
     */
    private ResponseEntity<Map<String, Object>> badRequest(String message) {
        Map<String, Object> response = new HashMap<>();
        response.put("success", false);
        response.put("data", null);
        response.put("message", message);
        return ResponseEntity.badRequest().body(response);
    }

    /**
     * 构建服务器内部错误（500）响应。
     */
    private ResponseEntity<Map<String, Object>> error(String message) {
        Map<String, Object> response = new HashMap<>();
        response.put("success", false);
        response.put("data", null);
        response.put("message", message);
        return ResponseEntity.internalServerError().body(response);
    }

    /**
     * 将请求体转换为厂商配置对象。
     */
    private AiProviderProfile toProfile(Map<String, Object> body) {
        AiProviderProfile profile = new AiProviderProfile();
        profile.setId(readString(body, "id"));
        profile.setName(readString(body, "name"));
        profile.setVendor(readString(body, "vendor"));
        profile.setBaseUrl(readString(body, "baseUrl"));
        // 仅当请求体显式包含 apiKey 时覆盖，未传（null）表示保留原值
        profile.setApiKey(body != null && body.containsKey("apiKey") && body.get("apiKey") != null
                ? String.valueOf(body.get("apiKey"))
                : null);
        profile.setModel(readString(body, "model"));
        return profile;
    }

    /**
     * 读取请求体中的字符串字段。
     */
    private String readString(Map<String, Object> body, String key) {
        if (body == null) {
            return null;
        }
        Object value = body.get(key);
        return value == null ? null : String.valueOf(value);
    }

    /**
     * 读取请求体中的布尔字段，兼容布尔值与字符串形式。
     */
    private boolean readBoolean(Map<String, Object> body, String key) {
        if (body == null) {
            return false;
        }
        Object value = body.get(key);
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof String) {
            return Boolean.parseBoolean((String) value);
        }
        return false;
    }
}
