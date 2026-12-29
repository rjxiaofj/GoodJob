// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.liepin;

import com.goodjob.application.entity.AiEntity;
import com.goodjob.application.entity.LiepinConfigEntity;
import com.goodjob.application.mapper.ConfigMapper;
import com.goodjob.application.service.AiService;
import com.goodjob.application.service.BossService;
import com.goodjob.application.service.ConfigService;
import com.goodjob.application.service.Job51Service;
import com.goodjob.application.service.LiepinService;
import com.goodjob.application.service.ZhilianService;
import com.microsoft.playwright.Page;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 猎聘投递逻辑单元测试（纯 JUnit + Mockito，不启动真实浏览器、不发送任何消息）
 */
class LiepinDeliveryLogicTest {

    private static List<String> list(String... values) {
        return new ArrayList<>(Arrays.asList(values));
    }

    private static Liepin newLiepin(LiepinConfig config, Page page) {
        Liepin liepin = new Liepin();
        liepin.setConfig(config);
        liepin.setPage(page);
        return liepin;
    }

    // ==================== buildSearchUrl 测试 ====================

    @Test
    void buildSearchUrlEncodesChineseKeyword() {
        LiepinConfig config = new LiepinConfig();
        Liepin liepin = newLiepin(config, null);

        String url = liepin.buildSearchUrl("Java开发");
        assertTrue(url.startsWith("https://www.liepin.com/zhaopin/?"));
        assertTrue(url.contains("currentPage=0"));
        // 中文应被 UTF-8 URL 编码
        assertTrue(url.contains("key=Java%E5%BC%80%E5%8F%91"), "实际 URL: " + url);
        assertFalse(url.contains("Java开发"));
    }

    @Test
    void buildSearchUrlEncodesSpecialCharactersAndSpaces() {
        LiepinConfig config = new LiepinConfig();
        Liepin liepin = newLiepin(config, null);

        String cppUrl = liepin.buildSearchUrl("C++");
        assertTrue(cppUrl.contains("key=C%2B%2B"), "实际 URL: " + cppUrl);

        String spaceUrl = liepin.buildSearchUrl("Java 开发");
        assertTrue(spaceUrl.contains("key=Java+%E5%BC%80%E5%8F%91"), "实际 URL: " + spaceUrl);

        String specialUrl = liepin.buildSearchUrl("C# $开发");
        assertTrue(specialUrl.contains("key=C%23+%24%E5%BC%80%E5%8F%91"), "实际 URL: " + specialUrl);
    }

    @Test
    void buildSearchUrlIgnoresEmptyKeyword() {
        LiepinConfig config = new LiepinConfig();
        Liepin liepin = newLiepin(config, null);

        for (String keyword : new String[]{null, "", "   ", "\"\"", " \u201C\u201D "}) {
            String url = liepin.buildSearchUrl(keyword);
            assertFalse(url.contains("key="), "空关键词不应拼接 key: " + url);
            assertTrue(url.endsWith("currentPage=0"), "实际 URL: " + url);
        }
    }

    @Test
    void buildSearchUrlIncludesTrimmedAndEncodedCityAndSalary() {
        LiepinConfig config = new LiepinConfig();
        config.setCityCode(" 北京 ");
        config.setSalary(" 30-50万 ");
        Liepin liepin = newLiepin(config, null);

        String url = liepin.buildSearchUrl(" Java ");
        // city 与 dq 均使用编码后的城市，salary 做 trim 与编码，key 做 trim 与编码
        assertTrue(url.contains("city=%E5%8C%97%E4%BA%AC&dq=%E5%8C%97%E4%BA%AC"), "实际 URL: " + url);
        assertTrue(url.contains("salary=30-50%E4%B8%87"), "实际 URL: " + url);
        assertTrue(url.contains("key=Java"), "实际 URL: " + url);
        assertFalse(url.contains("+%E5%8C%97%E4%BA%AC"), "城市编码前后空白应被 trim: " + url);
    }

    @Test
    void buildSearchUrlSkipsBlankCityAndSalary() {
        LiepinConfig config = new LiepinConfig();
        config.setCityCode("   ");
        config.setSalary("");
        Liepin liepin = newLiepin(config, null);

        String url = liepin.buildSearchUrl("测试");
        assertFalse(url.contains("city="), "实际 URL: " + url);
        assertFalse(url.contains("dq="), "实际 URL: " + url);
        assertFalse(url.contains("salary="), "实际 URL: " + url);
        assertTrue(url.contains("key=%E6%B5%8B%E8%AF%95"), "实际 URL: " + url);
    }

    // ==================== 按钮分类逻辑测试 ====================

    @Test
    void classifyActionButtonFindsChatButtonAmongOtherButtons() {
        // 混排场景：收藏等无关按钮不应覆盖“聊一聊”的判断
        assertEquals(Liepin.ActionButton.CHAT,
                Liepin.classifyActionButton(list("收藏", "举报", "聊一聊")));
        assertEquals(Liepin.ActionButton.CHAT,
                Liepin.classifyActionButton(list("聊一聊", "收藏")));
        assertEquals(Liepin.ActionButton.CHAT,
                Liepin.classifyActionButton(list("收藏", "立即沟通")));
    }

    @Test
    void classifyActionButtonPrefersChatOverContinue() {
        assertEquals(Liepin.ActionButton.CHAT,
                Liepin.classifyActionButton(list("继续聊", "聊一聊")));
        assertEquals(Liepin.ActionButton.CHAT,
                Liepin.classifyActionButton(list("收藏", "继续聊", "立即沟通")));
    }

    @Test
    void classifyActionButtonDetectsContinueButton() {
        assertEquals(Liepin.ActionButton.CONTINUE,
                Liepin.classifyActionButton(list("收藏", "继续聊")));
        assertEquals(Liepin.ActionButton.CONTINUE,
                Liepin.classifyActionButton(list("继续沟通")));
        assertEquals(Liepin.ActionButton.CONTINUE,
                Liepin.classifyActionButton(list(" 继续聊 ")));
    }

    @Test
    void classifyActionButtonReturnsOtherForIrrelevantOrEmptyButtons() {
        assertEquals(Liepin.ActionButton.OTHER,
                Liepin.classifyActionButton(list("收藏", "举报", "分享")));
        assertEquals(Liepin.ActionButton.OTHER, Liepin.classifyActionButton(list("")));
        assertEquals(Liepin.ActionButton.OTHER, Liepin.classifyActionButton(Collections.emptyList()));
        assertEquals(Liepin.ActionButton.OTHER, Liepin.classifyActionButton(null));
    }

    // ==================== 日上限/风控提示词识别测试 ====================

    @Test
    void isDailyLimitOrRiskMessageRecognizesLimitAndRiskTexts() {
        assertTrue(Liepin.isDailyLimitOrRiskMessage("今日沟通已达上限，请明天再试"));
        assertTrue(Liepin.isDailyLimitOrRiskMessage("您今日沟通已达上限"));
        assertTrue(Liepin.isDailyLimitOrRiskMessage("已达上限"));
        assertTrue(Liepin.isDailyLimitOrRiskMessage("操作频率过快，请稍后再试"));
        assertTrue(Liepin.isDailyLimitOrRiskMessage("登录已失效，请重新登录"));
        assertTrue(Liepin.isDailyLimitOrRiskMessage("登录过期"));
    }

    @Test
    void isDailyLimitOrRiskMessageIgnoresNormalText() {
        assertFalse(Liepin.isDailyLimitOrRiskMessage("岗位职责：负责后端系统开发与维护"));
        assertFalse(Liepin.isDailyLimitOrRiskMessage(""));
        assertFalse(Liepin.isDailyLimitOrRiskMessage("   "));
        assertFalse(Liepin.isDailyLimitOrRiskMessage(null));
    }

    @Test
    void isEmptyStateTextRecognizesEmptyResultTexts() {
        assertTrue(Liepin.isEmptyStateText("暂无相关职位，换个关键词试试"));
        assertTrue(Liepin.isEmptyStateText("没有找到相关职位"));
        assertFalse(Liepin.isEmptyStateText("Java开发工程师"));
        assertFalse(Liepin.isEmptyStateText(null));
    }

    // ==================== extractJobIdFromAttributes 测试 ====================

    @Test
    void extractJobIdFromEncodedChatExt() {
        String chatExt = "%7B%22jobId%22%3A%2212345%22%7D";
        assertEquals(12345L, Liepin.extractJobIdFromAttributes(chatExt, null, null));
    }

    @Test
    void extractJobIdFromRawAndEscapedCardExt() {
        // 原始 JSON（字符串形式 jobId）
        assertEquals(67890L, Liepin.extractJobIdFromAttributes(null, "{\"jobId\":\"67890\"}", null));
        // 原始 JSON（数字形式 jobId）
        assertEquals(2468L, Liepin.extractJobIdFromAttributes(null, "{\"jobId\":2468}", null));
        // 转义 JSON（历史页面 data-tlg-ext 格式）
        assertEquals(999L, Liepin.extractJobIdFromAttributes(null, "{\\\"jobId\\\":\\\"999\\\"}", null));
    }

    @Test
    void extractJobIdFromScmAttribute() {
        assertEquals(777L, Liepin.extractJobIdFromAttributes(null, null, "a=1&jobId=777&b=2"));
        assertEquals(888L, Liepin.extractJobIdFromAttributes(null, null, "jobId=888"));
    }

    @Test
    void extractJobIdPrefersChatExtOverCardExtAndScm() {
        assertEquals(111L, Liepin.extractJobIdFromAttributes(
                "%7B%22jobId%22%3A%22111%22%7D",
                "{\"jobId\":\"222\"}",
                "jobId=333"));
    }

    @Test
    void extractJobIdReturnsNullForMissingOrInvalidAttributes() {
        assertNull(Liepin.extractJobIdFromAttributes(null, null, null));
        assertNull(Liepin.extractJobIdFromAttributes("", "   ", ""));
        assertNull(Liepin.extractJobIdFromAttributes("not-json", "also-bad", "no-id-here"));
        assertNull(Liepin.extractJobIdFromAttributes("%7B%22jobId%22%3A%220%22%7D", null, null));
    }

    // ==================== 多关键词执行 / shouldStop / 空关键词测试 ====================

    @Test
    void executeReturnsZeroWhenKeywordsNullOrEmpty() {
        Page page = mock(Page.class);
        LiepinConfig config = new LiepinConfig();
        config.setKeywords(null);
        Liepin liepin = newLiepin(config, page);
        assertEquals(0, liepin.execute());

        config.setKeywords(Collections.emptyList());
        assertEquals(0, liepin.execute());
        verify(page, never()).navigate(anyString());
    }

    @Test
    void executeSkipsBlankKeywordsWithoutNavigation() {
        Page page = mock(Page.class);
        LiepinConfig config = new LiepinConfig();
        config.setKeywords(list("", "   ", "\"\"", "\u201C\u201D"));
        Liepin liepin = newLiepin(config, page);

        assertEquals(0, liepin.execute());
        verify(page, never()).navigate(anyString());
    }

    @Test
    void executeStopsImmediatelyWhenShouldStopIsTrue() {
        Page page = mock(Page.class);
        LiepinConfig config = new LiepinConfig();
        config.setKeywords(list("Java", "Python"));
        Liepin liepin = newLiepin(config, page);
        liepin.setShouldStopCallback(() -> true);

        assertEquals(0, liepin.execute());
        verify(page, never()).navigate(anyString());
    }

    @Test
    void executeContinuesNextKeywordAfterSingleKeywordFailure() {
        Page page = mock(Page.class);
        // 模拟第一个关键词页面导航抛异常，验证不会中断后续关键词
        doThrow(new RuntimeException("导航失败")).when(page).navigate(anyString());
        LiepinConfig config = new LiepinConfig();
        config.setKeywords(list("Java", "C++"));
        Liepin liepin = newLiepin(config, page);

        assertEquals(0, liepin.execute());
        verify(page, times(2)).navigate(anyString());
        verify(page).navigate(contains("key=Java"));
        verify(page).navigate(contains("key=C%2B%2B"));
    }

    @Test
    void executeHonorsShouldStopBetweenKeywords() {
        Page page = mock(Page.class);
        doThrow(new RuntimeException("导航失败")).when(page).navigate(anyString());
        LiepinConfig config = new LiepinConfig();
        config.setKeywords(list("Java", "Python", "Go"));
        Liepin liepin = newLiepin(config, page);
        // 第一次检查返回 false（执行第一个关键词），之后返回 true（停止后续关键词）
        AtomicInteger calls = new AtomicInteger();
        liepin.setShouldStopCallback(() -> calls.incrementAndGet() > 1);

        assertEquals(0, liepin.execute());
        verify(page, times(1)).navigate(anyString());
        verify(page).navigate(contains("key=Java"));
    }

    @Test
    void prepareResetsRuntimeState() {
        Page page = mock(Page.class);
        LiepinConfig config = new LiepinConfig();
        config.setKeywords(Collections.emptyList());
        Liepin liepin = newLiepin(config, page);

        // 先执行一次 prepare，确认初始状态干净
        liepin.prepare();
        assertFalse(liepin.isReachedDailyLimit());
        assertFalse(liepin.isLoginInvalid());
        assertNotNull(liepin.getStartDate());
        // 再次调用 prepare 不应重复注册监听（避免同一 Page 多次绑定）
        liepin.prepare();
        verify(page, times(1)).onRequest(any());
        verify(page, times(1)).onResponse(any());
    }

    // ==================== 招呼语解析测试 ====================

    /** 通过反射注入私有字段（模拟 Spring @Autowired） */
    private static void injectField(Object target, String fieldName, Object value) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException("注入字段失败: " + fieldName, e);
        }
    }

    private static AiEntity aiConfigWithIntroduce(String introduce) {
        AiEntity entity = new AiEntity();
        entity.setIntroduce(introduce);
        return entity;
    }

    @Test
    void resolveGreetingMessageSanitizesCustomSayHi() {
        LiepinConfig config = new LiepinConfig();
        // 包含首尾空白、包裹引号、换行与多余空白
        config.setSayHi("  \u201C您好，\n  期待与您沟通！\u201D  ");
        Liepin liepin = newLiepin(config, null);

        assertEquals("您好， 期待与您沟通！", liepin.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));

        config.setSayHi("  你好  ");
        assertEquals("你好", liepin.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));
    }

    @Test
    void resolveGreetingMessageUsesSayHiDirectlyWhenAiDisabled() {
        LiepinConfig config = new LiepinConfig();
        config.setSayHi("自定义招呼语");
        config.setEnableAI(false);
        Liepin liepin = newLiepin(config, null);
        AiService aiService = mock(AiService.class);
        injectField(liepin, "aiService", aiService);

        assertEquals("自定义招呼语", liepin.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));
        // 未开启 AI 时不应触发任何 AI 调用
        verifyNoInteractions(aiService);
    }

    @Test
    void resolveGreetingMessageFallsBackToSayHiWhenAiThrows() {
        LiepinConfig config = new LiepinConfig();
        config.setSayHi("兜底招呼语");
        config.setEnableAI(true);
        Liepin liepin = newLiepin(config, null);
        AiService aiService = mock(AiService.class);
        when(aiService.getAiConfig()).thenReturn(aiConfigWithIntroduce("8年Java后端经验"));
        when(aiService.sendRequest(anyString())).thenThrow(new RuntimeException("AI服务异常"));
        injectField(liepin, "aiService", aiService);

        assertEquals("兜底招呼语", liepin.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));
    }

    @Test
    void resolveGreetingMessageFallsBackToSayHiWhenAiReturnsBlank() {
        LiepinConfig config = new LiepinConfig();
        config.setSayHi("兜底招呼语");
        config.setEnableAI(true);
        Liepin liepin = newLiepin(config, null);
        AiService aiService = mock(AiService.class);
        when(aiService.getAiConfig()).thenReturn(aiConfigWithIntroduce("8年Java后端经验"));
        when(aiService.sendRequest(anyString())).thenReturn("   \n  ");
        injectField(liepin, "aiService", aiService);

        assertEquals("兜底招呼语", liepin.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));
    }

    @Test
    void resolveGreetingMessageUsesAiGeneratedGreetingWhenEnabled() {
        LiepinConfig config = new LiepinConfig();
        config.setSayHi("参考招呼语");
        config.setEnableAI(true);
        Liepin liepin = newLiepin(config, null);
        AiService aiService = mock(AiService.class);
        when(aiService.getAiConfig()).thenReturn(aiConfigWithIntroduce("8年Java后端经验"));
        when(aiService.sendRequest(anyString())).thenReturn("  \"您好，我有8年Java经验，期待沟通\"  ");
        injectField(liepin, "aiService", aiService);

        assertEquals("您好，我有8年Java经验，期待沟通",
                liepin.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));
        verify(aiService, times(1)).sendRequest(anyString());
    }

    @Test
    void resolveGreetingMessageReturnsNullWhenSayHiBlankAndAiDisabled() {
        LiepinConfig config = new LiepinConfig();
        config.setSayHi("   ");
        config.setEnableAI(false);
        Liepin liepin = newLiepin(config, null);

        assertNull(liepin.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));

        // sayHi 为 null 时同样返回 null
        config.setSayHi(null);
        assertNull(liepin.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));
    }

    @Test
    void resolveGreetingMessageFallsBackWhenAiIntroduceMissing() {
        LiepinConfig config = new LiepinConfig();
        config.setSayHi("自定义招呼语");
        config.setEnableAI(true);
        Liepin liepin = newLiepin(config, null);
        AiService aiService = mock(AiService.class);
        when(aiService.getAiConfig()).thenReturn(aiConfigWithIntroduce("  "));
        injectField(liepin, "aiService", aiService);

        assertEquals("自定义招呼语", liepin.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));
        verify(aiService, never()).sendRequest(anyString());
    }

    // ==================== LiepinConfig 新字段透传测试 ====================

    @Test
    void liepinConfigNewFieldsPassThrough() {
        LiepinConfig config = new LiepinConfig();
        config.setSayHi("你好，期待沟通");
        config.setEnableAI(true);
        assertEquals("你好，期待沟通", config.getSayHi());
        assertTrue(config.getEnableAI());

        config.setEnableAI(false);
        assertFalse(config.getEnableAI());
    }

    @Test
    void configServiceMapsSayHiAndEnableAIFromEntity() {
        ConfigMapper configMapper = mock(ConfigMapper.class);
        LiepinService liepinService = mock(LiepinService.class);
        BossService bossService = mock(BossService.class);
        ZhilianService zhilianService = mock(ZhilianService.class);
        Job51Service job51Service = mock(Job51Service.class);
        ConfigService configService = new ConfigService(
                configMapper, liepinService, bossService, zhilianService, job51Service);

        LiepinConfigEntity entity = new LiepinConfigEntity();
        entity.setSayHi("实体招呼语");
        entity.setEnableAI(true);
        when(liepinService.getFirstConfig()).thenReturn(entity);

        LiepinConfig config = configService.getLiepinConfig();
        assertEquals("实体招呼语", config.getSayHi());
        assertTrue(config.getEnableAI());

        // enableAI 为 null 时应安全映射为 false
        entity.setEnableAI(null);
        LiepinConfig config2 = configService.getLiepinConfig();
        assertFalse(config2.getEnableAI());
    }

    // ==================== 城市名解析测试 ====================

    private static ConfigService newConfigServiceWithCity(LiepinService liepinService, String city) {
        ConfigMapper configMapper = mock(ConfigMapper.class);
        BossService bossService = mock(BossService.class);
        ZhilianService zhilianService = mock(ZhilianService.class);
        Job51Service job51Service = mock(Job51Service.class);
        LiepinConfigEntity entity = new LiepinConfigEntity();
        entity.setCity(city);
        when(liepinService.getFirstConfig()).thenReturn(entity);
        return new ConfigService(
                configMapper, liepinService, bossService, zhilianService, job51Service);
    }

    @Test
    void configServiceResolvesCityFromBuiltinTableWhenDatabaseMisses() {
        LiepinService liepinService = mock(LiepinService.class);
        // 模拟数据库缺少该城市记录
        when(liepinService.getCodeByTypeAndName(eq("city"), anyString())).thenReturn("");
        when(liepinService.getNameByTypeAndCode(eq("city"), anyString())).thenReturn("");

        // 「福州」-> 090020
        ConfigService service1 = newConfigServiceWithCity(liepinService, "福州");
        assertEquals("090020", service1.getLiepinConfig().getCityCode());

        // 「福州市」应去掉末尾“市”字后同样解析为 090020
        ConfigService service2 = newConfigServiceWithCity(liepinService, "福州市");
        assertEquals("090020", service2.getLiepinConfig().getCityCode());

        // 带前后空白也应正常解析
        ConfigService service3 = newConfigServiceWithCity(liepinService, "  福州市  ");
        assertEquals("090020", service3.getLiepinConfig().getCityCode());
    }

    @Test
    void configServicePrefersDatabaseCityCode() {
        LiepinService liepinService = mock(LiepinService.class);
        when(liepinService.getCodeByTypeAndName("city", "福州")).thenReturn("999999");
        ConfigService service = newConfigServiceWithCity(liepinService, "福州市");
        assertEquals("999999", service.getLiepinConfig().getCityCode());
    }

    @Test
    void configServiceAcceptsNumericCityCodeAndFallsBackForUnknownCity() {
        LiepinService liepinService = mock(LiepinService.class);
        when(liepinService.getCodeByTypeAndName(eq("city"), anyString())).thenReturn("");
        when(liepinService.getNameByTypeAndCode(eq("city"), anyString())).thenReturn("");

        // 纯数字编码直接使用
        ConfigService numeric = newConfigServiceWithCity(liepinService, "050090");
        assertEquals("050090", numeric.getLiepinConfig().getCityCode());

        // 无法识别的城市不抛异常，回退全国编码
        ConfigService unknown = newConfigServiceWithCity(liepinService, "不存在的城市");
        assertDoesNotThrow(unknown::getLiepinConfig);
        assertEquals("410", unknown.getLiepinConfig().getCityCode());
    }

    // ==================== 期望薪资统一联动测试 ====================

    private static ConfigService newConfigServiceWithSalary(String expectedSalary, String salaryCode) {
        ConfigMapper configMapper = mock(ConfigMapper.class);
        LiepinService liepinService = mock(LiepinService.class);
        BossService bossService = mock(BossService.class);
        ZhilianService zhilianService = mock(ZhilianService.class);
        Job51Service job51Service = mock(Job51Service.class);
        LiepinConfigEntity entity = new LiepinConfigEntity();
        entity.setExpectedSalary(expectedSalary);
        entity.setSalaryCode(salaryCode);
        when(liepinService.getFirstConfig()).thenReturn(entity);
        return new ConfigService(
                configMapper, liepinService, bossService, zhilianService, job51Service);
    }

    @Test
    void configServiceUnifiesSalaryRangeFormats() {
        // 5-15：过滤用 5-15，URL 用 5$15
        LiepinConfig config1 = newConfigServiceWithSalary("5-15", null).getLiepinConfig();
        assertEquals("5-15", config1.getExpectedSalary());
        assertEquals("5$15", config1.getSalary());

        // 5$15：自动转为过滤用 5-15，URL 仍为 5$15
        LiepinConfig config2 = newConfigServiceWithSalary("5$15", null).getLiepinConfig();
        assertEquals("5-15", config2.getExpectedSalary());
        assertEquals("5$15", config2.getSalary());

        // 5~15：同样自动归一化
        LiepinConfig config3 = newConfigServiceWithSalary("5~15", null).getLiepinConfig();
        assertEquals("5-15", config3.getExpectedSalary());
        assertEquals("5$15", config3.getSalary());

        // expectedSalary 为空时回退读取 salaryCode
        LiepinConfig config4 = newConfigServiceWithSalary("  ", "5-15").getLiepinConfig();
        assertEquals("5-15", config4.getExpectedSalary());
        assertEquals("5$15", config4.getSalary());

        // 两者都为空时不设置薪资
        LiepinConfig config5 = newConfigServiceWithSalary(null, null).getLiepinConfig();
        assertEquals("", config5.getExpectedSalary());
        assertEquals("", config5.getSalary());
    }

    @Test
    void configServiceSalaryUsedInSearchUrl() {
        LiepinConfig config = newConfigServiceWithSalary("5-15", null).getLiepinConfig();
        Liepin liepin = newLiepin(config, null);
        String url = liepin.buildSearchUrl("Java");
        // salary 参数为 5$15 的 URL 编码形式 5%2415
        assertTrue(url.contains("salary=5%2415"), "实际 URL: " + url);
    }
}
