// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.application.service;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.json.JSONArray;
import org.json.JSONObject;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 多厂商 AI 配置卡片服务。
 * <p>
 * 通过 {@link ConfigService} 的 config 表保存全部厂商卡片（{@code AI_PROVIDERS}，JSON 数组字符串）
 * 与当前激活卡片 ID（{@code AI_ACTIVE_PROVIDER_ID}）。在激活、更新激活卡片或删除激活卡片时，
 * 会把选中卡片的 baseUrl/apiKey/model 同步写入 {@code BASE_URL}/{@code API_KEY}/{@code MODEL}，
 * 从而保证现有的 {@link AiService} 与 env-config 读取逻辑无缝兼容。
 * </p>
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AiProviderService {

    /** 所有 AI 厂商配置卡片（JSON 数组字符串）的配置键 */
    public static final String KEY_PROVIDERS = "AI_PROVIDERS";
    /** 当前激活厂商卡片 ID 的配置键 */
    public static final String KEY_ACTIVE_PROVIDER_ID = "AI_ACTIVE_PROVIDER_ID";
    /** 兼容现有 AiService 的基础地址配置键 */
    public static final String KEY_BASE_URL = "BASE_URL";
    /** 兼容现有 AiService 的 API Key 配置键 */
    public static final String KEY_API_KEY = "API_KEY";
    /** 兼容现有 AiService 的模型名称配置键 */
    public static final String KEY_MODEL = "MODEL";

    /** 连通性测试时发送的固定提示词 */
    private static final String TEST_PROMPT = "请只回复OK";
    /** 时间格式化器：yyyy-MM-dd HH:mm:ss */
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ConfigService configService;
    private final AiService aiService;

    // ======================= 数据模型 =======================

    /**
     * 单个 AI 厂商配置卡片。
     */
    @Data
    public static class AiProviderProfile {
        /** 卡片唯一标识，新建时由服务端生成 UUID */
        private String id;
        /** 卡片显示名称 */
        private String name;
        /** 厂商标识，如 openai/deepseek/qwen/zhipu/moonshot/anthropic/gemini/custom */
        private String vendor;
        /** 接口基础地址，如 https://api.deepseek.com/v1 */
        private String baseUrl;
        /** API Key，本地 Ollama/代理可为空字符串 */
        private String apiKey;
        /** 模型名称 */
        private String model;
        /** 最近更新时间，格式 yyyy-MM-dd HH:mm:ss */
        private String updatedAt;
    }

    /**
     * 厂商卡片列表及当前激活 ID 的返回载体。
     */
    @Data
    public static class AiProvidersPayload {
        /** 全部厂商配置卡片 */
        private List<AiProviderProfile> providers;
        /** 当前激活卡片 ID，可能为空字符串 */
        private String activeId;

        public AiProvidersPayload() {
        }

        public AiProvidersPayload(List<AiProviderProfile> providers, String activeId) {
            this.providers = providers;
            this.activeId = activeId;
        }
    }

    /**
     * 单个厂商连通性测试结果。
     */
    @Data
    public static class AiProviderTestResult {
        /** 是否测试成功 */
        private boolean success;
        /** 请求耗时（毫秒） */
        private long latencyMs;
        /** AI 返回的回复内容（成功时填充） */
        private String reply;
        /** 结果说明或错误信息 */
        private String message;
    }

    // ======================= 核心业务方法 =======================

    /**
     * 获取全部厂商配置卡片。
     * <p>
     * 首次加载时若 {@code AI_PROVIDERS} 为空，但旧的 {@code BASE_URL}/{@code API_KEY}/{@code MODEL}
     * 任一非空，则自动迁移生成一张默认卡片并持久化；若 activeId 指向的卡片不存在且列表非空，
     * 自动校正为第一张卡片的 id。
     * </p>
     *
     * @return 厂商卡片列表与当前激活 ID
     */
    public AiProvidersPayload listProviders() {
        // 1. 读取并解析已保存的厂商卡片列表
        List<AiProviderProfile> providers = parseProviders(configService.getConfigValue(KEY_PROVIDERS));
        String activeId = configService.getConfigValue(KEY_ACTIVE_PROVIDER_ID);

        // 2. 首次迁移兜底：卡片为空但旧配置有值时，构建一张默认卡片
        if (providers.isEmpty()) {
            String baseUrl = configService.getConfigValue(KEY_BASE_URL);
            String apiKey = configService.getConfigValue(KEY_API_KEY);
            String model = configService.getConfigValue(KEY_MODEL);
            boolean hasLegacyConfig = isNotBlank(baseUrl) || isNotBlank(apiKey) || isNotBlank(model);
            if (hasLegacyConfig) {
                AiProviderProfile migrated = new AiProviderProfile();
                migrated.setId(UUID.randomUUID().toString());
                String vendor = inferVendor(baseUrl, model);
                migrated.setVendor(vendor);
                migrated.setName(defaultDisplayName(vendor));
                migrated.setBaseUrl(baseUrl == null ? "" : baseUrl.trim());
                migrated.setApiKey(apiKey == null ? "" : apiKey.trim());
                migrated.setModel(model == null ? "" : model.trim());
                migrated.setUpdatedAt(nowText());
                providers.add(migrated);
                activeId = migrated.getId();

                // 持久化迁移结果，后续读取不再重复迁移
                configService.updateConfig(KEY_PROVIDERS, serializeProviders(providers));
                configService.updateConfig(KEY_ACTIVE_PROVIDER_ID, activeId);
                log.info("首次加载 AI 厂商配置，已从旧配置迁移默认卡片: vendor={}, name={}", vendor, migrated.getName());
                return new AiProvidersPayload(providers, activeId);
            }
            // 没有任何旧配置时返回空列表
            return new AiProvidersPayload(providers, activeId == null ? "" : activeId);
        }

        // 3. activeId 指向的卡片不存在时，自动校正为第一张卡片
        if (activeId == null || activeId.isBlank() || findById(providers, activeId) == null) {
            activeId = providers.get(0).getId();
            configService.updateConfig(KEY_ACTIVE_PROVIDER_ID, activeId);
            log.info("AI 激活厂商 ID 无效，已自动校正为第一张卡片: {}", activeId);
        }
        return new AiProvidersPayload(providers, activeId);
    }

    /**
     * 新增或保存一张厂商卡片。
     *
     * @param profile  厂商卡片数据
     * @param activate 是否保存后立即设为激活厂商
     * @return 最新的厂商卡片列表与激活 ID
     */
    public AiProvidersPayload saveProvider(AiProviderProfile profile, boolean activate) {
        validateProfile(profile);

        // 先读取当前列表（内部会完成首次迁移与 activeId 校正）
        AiProvidersPayload current = listProviders();
        List<AiProviderProfile> providers = current.getProviders();
        String activeId = current.getActiveId();

        // 判断是否为更新已有卡片
        String incomingId = profile.getId();
        AiProviderProfile existing = isNotBlank(incomingId) ? findById(providers, incomingId) : null;

        // 确定卡片 ID：更新沿用原 ID；新建且未传 ID 时生成 UUID
        String id = existing != null
                ? existing.getId()
                : (isNotBlank(incomingId) ? incomingId.trim() : UUID.randomUUID().toString());

        // 组装规范化后的目标卡片
        AiProviderProfile target = new AiProviderProfile();
        target.setId(id);
        target.setName(profile.getName().trim());
        target.setVendor(isNotBlank(profile.getVendor())
                ? profile.getVendor().trim()
                : inferVendor(profile.getBaseUrl(), profile.getModel()));
        target.setBaseUrl(profile.getBaseUrl().trim());
        // apiKey 为 null 时：更新已有卡片保留原值；新建卡片使用空字符串
        String apiKey;
        if (profile.getApiKey() == null) {
            apiKey = existing != null && existing.getApiKey() != null ? existing.getApiKey() : "";
        } else {
            apiKey = profile.getApiKey().trim();
        }
        target.setApiKey(apiKey);
        target.setModel(profile.getModel().trim());
        target.setUpdatedAt(nowText());

        // 原地更新或追加到列表末尾
        if (existing != null) {
            int index = providers.indexOf(existing);
            providers.set(index, target);
        } else {
            providers.add(target);
        }

        // 持久化厂商卡片列表
        configService.updateConfig(KEY_PROVIDERS, serializeProviders(providers));

        // 需要激活的情况：显式要求激活 / 当前没有激活卡片 / 保存的正是当前激活卡片
        boolean shouldActivate = activate
                || activeId == null
                || activeId.isBlank()
                || activeId.equals(id);
        if (shouldActivate) {
            activeId = id;
            configService.updateConfig(KEY_ACTIVE_PROVIDER_ID, activeId);
            syncActiveConfig(target);
        }

        log.info("保存 AI 厂商配置成功: id={}, name={}, vendor={}, activated={}",
                id, target.getName(), target.getVendor(), shouldActivate);
        return new AiProvidersPayload(providers, activeId == null ? "" : activeId);
    }

    /**
     * 更新指定 ID 的厂商卡片。
     *
     * @param id       要更新的卡片 ID
     * @param profile  新的卡片数据
     * @param activate 是否更新后立即设为激活厂商
     * @return 最新的厂商卡片列表与激活 ID
     */
    public AiProvidersPayload updateProvider(String id, AiProviderProfile profile, boolean activate) {
        AiProvidersPayload current = listProviders();
        if (!isNotBlank(id) || findById(current.getProviders(), id) == null) {
            throw new IllegalArgumentException("未找到指定的AI厂商配置");
        }
        if (profile == null) {
            throw new IllegalArgumentException("AI厂商配置不能为空");
        }
        // 强制使用路径中的 ID，避免请求体 ID 与路径不一致
        profile.setId(id);
        return saveProvider(profile, activate);
    }

    /**
     * 将指定 ID 的厂商卡片设为当前激活厂商，并同步基础配置。
     *
     * @param id 卡片 ID
     * @return 最新的厂商卡片列表与激活 ID
     */
    public AiProvidersPayload activateProvider(String id) {
        AiProvidersPayload current = listProviders();
        AiProviderProfile target = isNotBlank(id) ? findById(current.getProviders(), id) : null;
        if (target == null) {
            throw new IllegalArgumentException("未找到指定的AI厂商配置");
        }
        configService.updateConfig(KEY_ACTIVE_PROVIDER_ID, id);
        syncActiveConfig(target);
        log.info("已切换激活 AI 厂商: id={}, name={}", id, target.getName());
        return new AiProvidersPayload(current.getProviders(), id);
    }

    /**
     * 删除指定 ID 的厂商卡片。
     * <p>
     * 若删除的是当前激活卡片：剩余列表非空则自动激活第一张并同步基础配置；
     * 剩余列表为空则将激活 ID 置为空字符串。
     * </p>
     *
     * @param id 卡片 ID
     * @return 最新的厂商卡片列表与激活 ID
     */
    public AiProvidersPayload deleteProvider(String id) {
        AiProvidersPayload current = listProviders();
        List<AiProviderProfile> providers = current.getProviders();
        AiProviderProfile target = isNotBlank(id) ? findById(providers, id) : null;
        if (target == null) {
            throw new IllegalArgumentException("未找到指定的AI厂商配置");
        }

        String activeId = current.getActiveId();
        boolean wasActive = id.equals(activeId);
        providers.remove(target);

        // 先持久化删除后的卡片列表
        configService.updateConfig(KEY_PROVIDERS, serializeProviders(providers));

        if (wasActive) {
            if (!providers.isEmpty()) {
                // 自动回退到剩余的第一张卡片
                AiProviderProfile next = providers.get(0);
                activeId = next.getId();
                configService.updateConfig(KEY_ACTIVE_PROVIDER_ID, activeId);
                syncActiveConfig(next);
                log.info("删除当前激活 AI 厂商后自动切换到: id={}, name={}", next.getId(), next.getName());
            } else {
                // 没有剩余卡片，清空激活 ID
                activeId = "";
                configService.updateConfig(KEY_ACTIVE_PROVIDER_ID, "");
                log.info("已删除最后一张 AI 厂商卡片，激活 ID 已清空");
            }
        }
        return new AiProvidersPayload(providers, activeId == null ? "" : activeId);
    }

    /**
     * 使用指定配置发起一次真实连通性测试（不会修改当前激活配置）。
     *
     * @param profile 待测试的厂商配置；若传入 id 且 apiKey 为空，会自动补全已保存卡片的 apiKey
     * @return 测试结果（成功标记、耗时、回复或错误信息）
     */
    public AiProviderTestResult testProvider(AiProviderProfile profile) {
        if (profile == null) {
            throw new IllegalArgumentException("AI厂商配置不能为空");
        }
        if (!isNotBlank(profile.getBaseUrl())) {
            throw new IllegalArgumentException("baseUrl 不能为空");
        }
        if (!isNotBlank(profile.getModel())) {
            throw new IllegalArgumentException("model 不能为空");
        }

        // apiKey 为空且带有 id 时，尝试从已保存的同 ID 卡片补全
        String apiKey = profile.getApiKey();
        if (isNotBlank(profile.getId()) && !isNotBlank(apiKey)) {
            try {
                AiProvidersPayload current = listProviders();
                AiProviderProfile saved = findById(current.getProviders(), profile.getId());
                if (saved != null && saved.getApiKey() != null) {
                    apiKey = saved.getApiKey();
                }
            } catch (Exception e) {
                // 读取已保存卡片失败不影响本次测试，继续使用传入的 apiKey
                log.warn("补全已保存厂商 apiKey 失败: {}", e.getMessage());
            }
        }

        String finalApiKey = apiKey == null ? "" : apiKey.trim();
        AiProviderTestResult result = new AiProviderTestResult();
        long start = System.currentTimeMillis();
        try {
            // 使用独立配置发送真实请求，不修改当前激活配置
            String reply = aiService.sendRequestWithConfig(
                    profile.getBaseUrl().trim(),
                    finalApiKey,
                    profile.getModel().trim(),
                    TEST_PROMPT);
            result.setSuccess(true);
            result.setReply(reply);
            result.setMessage("连通性测试成功");
        } catch (Exception e) {
            result.setSuccess(false);
            result.setMessage(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        } finally {
            result.setLatencyMs(System.currentTimeMillis() - start);
        }
        return result;
    }

    // ======================= 内部辅助方法 =======================

    /**
     * 校验厂商卡片必填字段：name、baseUrl、model 均不能为空白。
     */
    private void validateProfile(AiProviderProfile profile) {
        if (profile == null) {
            throw new IllegalArgumentException("AI厂商配置不能为空");
        }
        if (!isNotBlank(profile.getName())) {
            throw new IllegalArgumentException("卡片名称不能为空");
        }
        if (!isNotBlank(profile.getBaseUrl())) {
            throw new IllegalArgumentException("baseUrl 不能为空");
        }
        if (!isNotBlank(profile.getModel())) {
            throw new IllegalArgumentException("model 不能为空");
        }
    }

    /**
     * 把当前激活卡片的基础配置同步写入 BASE_URL/API_KEY/MODEL，兼容现有 AiService。
     */
    private void syncActiveConfig(AiProviderProfile profile) {
        configService.updateConfig(KEY_BASE_URL, profile.getBaseUrl());
        configService.updateConfig(KEY_API_KEY, profile.getApiKey() == null ? "" : profile.getApiKey());
        configService.updateConfig(KEY_MODEL, profile.getModel());
    }

    /**
     * 根据 baseUrl 与 model 粗略推断厂商标识。
     */
    static String inferVendor(String baseUrl, String model) {
        String text = ((baseUrl == null ? "" : baseUrl) + " " + (model == null ? "" : model)).toLowerCase();
        if (text.contains("deepseek")) return "deepseek";
        if (text.contains("openai")) return "openai";
        if (text.contains("dashscope") || text.contains("qwen")) return "qwen";
        if (text.contains("bigmodel") || text.contains("zhipu")) return "zhipu";
        if (text.contains("moonshot")) return "moonshot";
        if (text.contains("anthropic") || text.contains("claude")) return "anthropic";
        if (text.contains("gemini") || text.contains("generativelanguage")) return "gemini";
        return "custom";
    }

    /**
     * 根据厂商标识生成默认卡片显示名称。
     */
    private static String defaultDisplayName(String vendor) {
        return switch (vendor) {
            case "deepseek" -> "DeepSeek";
            case "openai" -> "OpenAI";
            case "qwen" -> "通义千问";
            case "zhipu" -> "智谱AI";
            case "moonshot" -> "Moonshot";
            case "anthropic" -> "Anthropic";
            case "gemini" -> "Gemini";
            default -> "自定义AI";
        };
    }

    /**
     * 按 ID 查找卡片，找不到返回 null。
     */
    private static AiProviderProfile findById(List<AiProviderProfile> providers, String id) {
        if (providers == null || id == null) {
            return null;
        }
        for (AiProviderProfile p : providers) {
            if (id.equals(p.getId())) {
                return p;
            }
        }
        return null;
    }

    /**
     * 解析 AI_PROVIDERS JSON 字符串为卡片列表；空值或解析失败时返回空列表。
     */
    private List<AiProviderProfile> parseProviders(String json) {
        List<AiProviderProfile> list = new ArrayList<>();
        if (!isNotBlank(json)) {
            return list;
        }
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null) {
                    continue;
                }
                AiProviderProfile p = new AiProviderProfile();
                p.setId(obj.optString("id", ""));
                p.setName(obj.optString("name", ""));
                p.setVendor(obj.optString("vendor", ""));
                p.setBaseUrl(obj.optString("baseUrl", ""));
                p.setApiKey(obj.optString("apiKey", ""));
                p.setModel(obj.optString("model", ""));
                p.setUpdatedAt(obj.optString("updatedAt", ""));
                list.add(p);
            }
        } catch (Exception e) {
            log.warn("解析 AI_PROVIDERS 配置失败，将按空列表处理: {}", e.getMessage());
        }
        return list;
    }

    /**
     * 将卡片列表序列化为 JSON 数组字符串。
     */
    private String serializeProviders(List<AiProviderProfile> providers) {
        JSONArray array = new JSONArray();
        for (AiProviderProfile p : providers) {
            JSONObject obj = new JSONObject();
            obj.put("id", p.getId() == null ? "" : p.getId());
            obj.put("name", p.getName() == null ? "" : p.getName());
            obj.put("vendor", p.getVendor() == null ? "" : p.getVendor());
            obj.put("baseUrl", p.getBaseUrl() == null ? "" : p.getBaseUrl());
            obj.put("apiKey", p.getApiKey() == null ? "" : p.getApiKey());
            obj.put("model", p.getModel() == null ? "" : p.getModel());
            obj.put("updatedAt", p.getUpdatedAt() == null ? "" : p.getUpdatedAt());
            array.put(obj);
        }
        return array.toString();
    }

    /**
     * 当前时间的格式化文本。
     */
    private static String nowText() {
        return LocalDateTime.now().format(TIME_FORMATTER);
    }

    /**
     * 判断字符串是否非空白。
     */
    private static boolean isNotBlank(String value) {
        return value != null && !value.isBlank();
    }
}
