// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.application.service;

import com.goodjob.application.service.AiProviderService.AiProviderProfile;
import com.goodjob.application.service.AiProviderService.AiProviderTestResult;
import com.goodjob.application.service.AiProviderService.AiProvidersPayload;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@link AiProviderService} 单元测试。
 * <p>
 * 使用内存 Map 模拟 {@link ConfigService} 的配置读写，用 Mockito 模拟 {@link AiService}，
 * 不连接数据库、不发送任何真实网络请求。
 * </p>
 */
class AiProviderServiceTest {

    /** 内存配置表，模拟 config 表的 key-value 存储 */
    private Map<String, String> store;
    private ConfigService configService;
    private AiService aiService;
    private AiProviderService service;

    @BeforeEach
    void setUp() {
        store = new HashMap<>();
        configService = mock(ConfigService.class);
        aiService = mock(AiService.class);

        // getConfigValue 从内存 Map 读取
        when(configService.getConfigValue(anyString()))
                .thenAnswer(invocation -> store.get(invocation.getArgument(0)));
        // updateConfig 写入内存 Map（模拟 upsert）
        when(configService.updateConfig(anyString(), anyString()))
                .thenAnswer(invocation -> {
                    store.put(invocation.getArgument(0), invocation.getArgument(1));
                    return true;
                });

        service = new AiProviderService(configService, aiService);
    }

    /**
     * 构造一个待保存的厂商卡片。
     */
    private AiProviderProfile profile(String name, String vendor, String baseUrl, String apiKey, String model) {
        AiProviderProfile p = new AiProviderProfile();
        p.setName(name);
        p.setVendor(vendor);
        p.setBaseUrl(baseUrl);
        p.setApiKey(apiKey);
        p.setModel(model);
        return p;
    }

    @Test
    void firstLoadMigratesLegacyDeepSeekConfig() {
        store.put("BASE_URL", "https://api.deepseek.com/v1");
        store.put("API_KEY", "sk-deepseek");
        store.put("MODEL", "deepseek-chat");

        AiProvidersPayload payload = service.listProviders();

        assertEquals(1, payload.getProviders().size());
        AiProviderProfile p = payload.getProviders().get(0);
        assertNotNull(p.getId());
        assertEquals("deepseek", p.getVendor());
        assertEquals("DeepSeek", p.getName());
        assertEquals("https://api.deepseek.com/v1", p.getBaseUrl());
        assertEquals("sk-deepseek", p.getApiKey());
        assertEquals("deepseek-chat", p.getModel());
        assertNotNull(p.getUpdatedAt());
        assertEquals(p.getId(), payload.getActiveId());
        // 迁移结果应已持久化
        assertNotNull(store.get("AI_PROVIDERS"));
        assertEquals(p.getId(), store.get("AI_ACTIVE_PROVIDER_ID"));
    }

    @Test
    void firstLoadMigratesLegacyOpenAiConfig() {
        store.put("BASE_URL", "https://api.openai.com/v1");
        store.put("MODEL", "gpt-4o");

        AiProvidersPayload payload = service.listProviders();

        assertEquals(1, payload.getProviders().size());
        assertEquals("openai", payload.getProviders().get(0).getVendor());
        assertEquals("OpenAI", payload.getProviders().get(0).getName());
    }

    @Test
    void listProvidersFixesInvalidActiveId() {
        AiProviderProfile p1 = profile("卡片一", "custom", "http://localhost:11434/v1", "", "llama3");
        p1.setId("id-1");
        AiProvidersPayload saved = service.saveProvider(p1, true);
        // 人为写入一个不存在的激活 ID
        store.put("AI_ACTIVE_PROVIDER_ID", "not-exist");

        AiProvidersPayload payload = service.listProviders();

        assertEquals(saved.getProviders().get(0).getId(), payload.getActiveId());
        assertEquals("id-1", payload.getActiveId());
    }

    @Test
    void saveMultipleProvidersAndActivateAsRequested() {
        AiProvidersPayload p1 = service.saveProvider(
                profile("DeepSeek", "deepseek", "https://api.deepseek.com/v1", "sk-1", "deepseek-chat"), true);
        String id1 = p1.getProviders().get(0).getId();
        assertEquals(id1, p1.getActiveId());

        // 新增第二张卡片但不激活，当前激活仍为第一张
        AiProvidersPayload p2 = service.saveProvider(
                profile("OpenAI", "openai", "https://api.openai.com/v1", "sk-2", "gpt-4o"), false);
        assertEquals(2, p2.getProviders().size());
        assertEquals(id1, p2.getActiveId());
        String id2 = p2.getProviders().get(1).getId();

        // 新增第三张卡片并要求激活
        AiProvidersPayload p3 = service.saveProvider(
                profile("Qwen", "qwen", "https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-3", "qwen-plus"), true);
        assertEquals(3, p3.getProviders().size());
        assertEquals(p3.getProviders().get(2).getId(), p3.getActiveId());
        assertNotEquals(id2, p3.getActiveId());
    }

    @Test
    void activateProviderSyncsBaseConfig() {
        AiProvidersPayload p1 = service.saveProvider(
                profile("DeepSeek", "deepseek", "https://api.deepseek.com/v1", "sk-1", "deepseek-chat"), true);
        String id1 = p1.getProviders().get(0).getId();
        AiProvidersPayload p2 = service.saveProvider(
                profile("OpenAI", "openai", "https://api.openai.com/v1", "sk-2", "gpt-4o"), false);
        String id2 = p2.getProviders().get(1).getId();

        AiProvidersPayload activated = service.activateProvider(id2);

        assertEquals(id2, activated.getActiveId());
        assertEquals(id2, store.get("AI_ACTIVE_PROVIDER_ID"));
        assertEquals("https://api.openai.com/v1", store.get("BASE_URL"));
        assertEquals("sk-2", store.get("API_KEY"));
        assertEquals("gpt-4o", store.get("MODEL"));

        // 再切回第一张，验证同步更新
        service.activateProvider(id1);
        assertEquals("https://api.deepseek.com/v1", store.get("BASE_URL"));
        assertEquals("sk-1", store.get("API_KEY"));
        assertEquals("deepseek-chat", store.get("MODEL"));
    }

    @Test
    void updateActiveProviderSyncsConfigAndUpdateInactiveDoesNotOverwrite() {
        AiProvidersPayload p1 = service.saveProvider(
                profile("DeepSeek", "deepseek", "https://api.deepseek.com/v1", "sk-1", "deepseek-chat"), true);
        String id1 = p1.getProviders().get(0).getId();
        AiProvidersPayload p2 = service.saveProvider(
                profile("OpenAI", "openai", "https://api.openai.com/v1", "sk-2", "gpt-4o"), false);
        String id2 = p2.getProviders().get(1).getId();

        // 更新当前激活卡片（id1），应同步 BASE_URL/API_KEY/MODEL
        AiProviderProfile updatedActive = profile("DeepSeek新版", "deepseek",
                "https://api.deepseek.com/v2", "sk-new", "deepseek-reasoner");
        service.updateProvider(id1, updatedActive, false);
        assertEquals("https://api.deepseek.com/v2", store.get("BASE_URL"));
        assertEquals("sk-new", store.get("API_KEY"));
        assertEquals("deepseek-reasoner", store.get("MODEL"));
        assertEquals(id1, store.get("AI_ACTIVE_PROVIDER_ID"));

        // 更新非激活卡片（id2），不应覆盖当前激活配置
        AiProviderProfile updatedInactive = profile("OpenAI新版", "openai",
                "https://proxy.example.com/v1", "sk-other", "gpt-4.1");
        service.updateProvider(id2, updatedInactive, false);
        assertEquals("https://api.deepseek.com/v2", store.get("BASE_URL"));
        assertEquals("sk-new", store.get("API_KEY"));
        assertEquals("deepseek-reasoner", store.get("MODEL"));
        assertEquals(id1, store.get("AI_ACTIVE_PROVIDER_ID"));
    }

    @Test
    void updateProviderWithNullApiKeyPreservesOriginalKey() {
        AiProvidersPayload p1 = service.saveProvider(
                profile("DeepSeek", "deepseek", "https://api.deepseek.com/v1", "sk-original", "deepseek-chat"), true);
        String id = p1.getProviders().get(0).getId();

        AiProviderProfile patch = profile("DeepSeek", "deepseek", "https://api.deepseek.com/v1", null, "deepseek-chat");
        AiProvidersPayload updated = service.updateProvider(id, patch, false);

        assertEquals("sk-original", updated.getProviders().get(0).getApiKey());
        assertEquals("sk-original", store.get("API_KEY"));
    }

    @Test
    void deleteActiveProviderFallsBackToNextAndSyncsConfig() {
        AiProvidersPayload p1 = service.saveProvider(
                profile("DeepSeek", "deepseek", "https://api.deepseek.com/v1", "sk-1", "deepseek-chat"), true);
        String id1 = p1.getProviders().get(0).getId();
        AiProvidersPayload p2 = service.saveProvider(
                profile("OpenAI", "openai", "https://api.openai.com/v1", "sk-2", "gpt-4o"), false);
        String id2 = p2.getProviders().get(1).getId();

        // 删除当前激活卡片 id1，应回退到剩余第一张 id2
        AiProvidersPayload afterDelete = service.deleteProvider(id1);

        assertEquals(1, afterDelete.getProviders().size());
        assertEquals(id2, afterDelete.getActiveId());
        assertEquals(id2, store.get("AI_ACTIVE_PROVIDER_ID"));
        assertEquals("https://api.openai.com/v1", store.get("BASE_URL"));
        assertEquals("sk-2", store.get("API_KEY"));
        assertEquals("gpt-4o", store.get("MODEL"));
    }

    @Test
    void deleteLastProviderClearsActiveId() {
        AiProvidersPayload p1 = service.saveProvider(
                profile("DeepSeek", "deepseek", "https://api.deepseek.com/v1", "sk-1", "deepseek-chat"), true);
        String id1 = p1.getProviders().get(0).getId();

        AiProvidersPayload afterDelete = service.deleteProvider(id1);

        assertTrue(afterDelete.getProviders().isEmpty());
        assertEquals("", afterDelete.getActiveId());
        assertEquals("", store.get("AI_ACTIVE_PROVIDER_ID"));
    }

    @Test
    void saveProviderRejectsBlankRequiredFields() {
        assertThrows(IllegalArgumentException.class, () ->
                service.saveProvider(profile("", "custom", "http://localhost:11434/v1", "", "llama3"), false));
        assertThrows(IllegalArgumentException.class, () ->
                service.saveProvider(profile("名称", "custom", "  ", "", "llama3"), false));
        assertThrows(IllegalArgumentException.class, () ->
                service.saveProvider(profile("名称", "custom", "http://localhost:11434/v1", "", " "), false));
    }

    @Test
    void updateProviderRejectsUnknownId() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                service.updateProvider("missing-id",
                        profile("名称", "custom", "http://localhost:11434/v1", "", "llama3"), false));
        assertEquals("未找到指定的AI厂商配置", ex.getMessage());
    }

    @Test
    void testProviderDelegatesToAiServiceAndReportsSuccess() {
        when(aiService.sendRequestWithConfig(
                eq("https://api.deepseek.com/v1"), eq("sk-test"), eq("deepseek-chat"), anyString()))
                .thenReturn("OK");

        AiProviderTestResult result = service.testProvider(
                profile("DeepSeek", "deepseek", "https://api.deepseek.com/v1", "sk-test", "deepseek-chat"));

        assertTrue(result.isSuccess());
        assertEquals("OK", result.getReply());
        assertTrue(result.getLatencyMs() >= 0);
        verify(aiService).sendRequestWithConfig(
                eq("https://api.deepseek.com/v1"), eq("sk-test"), eq("deepseek-chat"), eq("请只回复OK"));
    }

    @Test
    void testProviderReportsFailureWhenAiServiceThrows() {
        when(aiService.sendRequestWithConfig(anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new RuntimeException("连接超时"));

        AiProviderTestResult result = service.testProvider(
                profile("DeepSeek", "deepseek", "https://api.deepseek.com/v1", "sk-test", "deepseek-chat"));

        assertFalse(result.isSuccess());
        assertNull(result.getReply());
        assertEquals("连接超时", result.getMessage());
        assertTrue(result.getLatencyMs() >= 0);
    }

    @Test
    void testProviderFillsApiKeyFromSavedCardWhenMissing() {
        AiProvidersPayload saved = service.saveProvider(
                profile("DeepSeek", "deepseek", "https://api.deepseek.com/v1", "sk-saved", "deepseek-chat"), true);
        String id = saved.getProviders().get(0).getId();
        when(aiService.sendRequestWithConfig(
                eq("https://api.deepseek.com/v1"), eq("sk-saved"), eq("deepseek-chat"), anyString()))
                .thenReturn("OK");

        AiProviderProfile testProfile = profile("DeepSeek", "deepseek",
                "https://api.deepseek.com/v1", "", "deepseek-chat");
        testProfile.setId(id);

        AiProviderTestResult result = service.testProvider(testProfile);

        assertTrue(result.isSuccess());
        verify(aiService).sendRequestWithConfig(
                eq("https://api.deepseek.com/v1"), eq("sk-saved"), eq("deepseek-chat"), eq("请只回复OK"));
    }
}
