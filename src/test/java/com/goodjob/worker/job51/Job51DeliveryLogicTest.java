// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.job51;

import com.goodjob.application.entity.AiEntity;
import com.goodjob.application.entity.Job51ConfigEntity;
import com.goodjob.application.mapper.Job51ConfigMapper;
import com.goodjob.application.mapper.Job51Mapper;
import com.goodjob.application.mapper.Job51OptionMapper;
import com.goodjob.application.service.AiService;
import com.goodjob.application.service.Job51Service;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 51job 投递纯逻辑单元测试
 * <p>
 * 仅测试不依赖浏览器/网络的纯逻辑方法：搜索 URL 构建、JSON jobId 提取、
 * 链接 jobId 解析、投递结果文案解析、日上限文案识别。
 */
class Job51DeliveryLogicTest {

    /**
     * 创建不带 Job51Service 的 Job51 实例（仅用于纯逻辑方法测试）
     */
    private static Job51 newJob51(Job51Config config) {
        Job51 job51 = new Job51(null);
        job51.setConfig(config);
        return job51;
    }

    private static List<String> list(String... values) {
        return Arrays.asList(values);
    }

    // ==================== buildSearchUrl ====================

    @Test
    void buildSearchUrlHasNoExtraAmpersandAtStart() {
        Job51Config config = new Job51Config();
        config.setJobArea(list());
        config.setSalary(list());

        String url = newJob51(config).buildSearchUrl("java");

        assertTrue(url.startsWith("https://we.51job.com/pc/search?"), "应以搜索基础 URL 开头");
        assertFalse(url.contains("?&"), "search? 后不应紧跟多余的 &");
        assertEquals("https://we.51job.com/pc/search?keyword=java", url);
    }

    @Test
    void buildSearchUrlEncodesChineseAndSpecialCharacters() {
        Job51Config config = new Job51Config();
        config.setJobArea(list());
        config.setSalary(list());
        Job51 job51 = newJob51(config);

        // 中文关键词应做 UTF-8 URL 编码，并先 trim 首尾空白
        String cnUrl = job51.buildSearchUrl("  Java开发  ");
        String expectedCnUrl = "https://we.51job.com/pc/search?keyword="
                + java.net.URLEncoder.encode("Java开发", java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(expectedCnUrl, cnUrl);

        // C++ 中的加号必须被编码为 %2B
        String cppUrl = job51.buildSearchUrl("C++");
        assertEquals("https://we.51job.com/pc/search?keyword=C%2B%2B", cppUrl);
    }

    @Test
    void buildSearchUrlFiltersBlankKeyword() {
        Job51Config config = new Job51Config();
        Job51 job51 = newJob51(config);

        assertEquals("", job51.buildSearchUrl(null));
        assertEquals("", job51.buildSearchUrl(""));
        assertEquals("", job51.buildSearchUrl("   "));
    }

    @Test
    void buildSearchUrlAppendsJobAreaAndSalaryCorrectly() {
        Job51Config config = new Job51Config();
        config.setJobArea(list("010000", "020000"));
        config.setSalary(list("001", "002"));

        String url = newJob51(config).buildSearchUrl("测试工程师");

        assertTrue(url.startsWith("https://we.51job.com/pc/search?jobArea=010000,020000&salary=001,002&keyword="),
                "jobArea 和 salary 应按顺序拼接且首个参数前无多余 &，实际为: " + url);
        assertFalse(url.contains("?&"));
        assertTrue(url.endsWith("keyword=%E6%B5%8B%E8%AF%95%E5%B7%A5%E7%A8%8B%E5%B8%88"));
    }

    @Test
    void buildSearchUrlIgnoresUnlimitedCodeAndHandlesNullConfig() {
        Job51Config config = new Job51Config();
        config.setJobArea(list("0", "010000"));
        config.setSalary(list("0"));

        String url = newJob51(config).buildSearchUrl("java");
        assertTrue(url.contains("jobArea=010000&"));
        assertFalse(url.contains("jobArea=0,"));
        assertFalse(url.contains("salary="));

        // config 为 null 时仍应能只带 keyword 构建
        String urlNoConfig = newJob51(null).buildSearchUrl(" java ");
        assertEquals("https://we.51job.com/pc/search?keyword=java", urlNoConfig);
    }

    // ==================== extractJobIdsFromJson ====================

    @Test
    void extractJobIdsFromDataItems() {
        String json = "{\"data\":{\"items\":[{\"jobId\":100001},{\"jobId\":\"100002\"},{\"jobId\":0},{\"jobId\":null},{\"other\":1}]}}";
        List<Long> ids = newJob51(null).extractJobIdsFromJson(json);
        assertEquals(List.of(100001L, 100002L), ids);
    }

    @Test
    void extractJobIdsFromResultbodyJobItems() {
        String json = "{\"resultbody\":{\"job\":{\"items\":[{\"jobId\":200001},{\"jobId\":200002}]}}}";
        List<Long> ids = newJob51(null).extractJobIdsFromJson(json);
        assertEquals(List.of(200001L, 200002L), ids);
    }

    @Test
    void extractJobIdsFromJobItems() {
        String json = "{\"job\":{\"items\":[{\"jobId\":300001}]}}";
        List<Long> ids = newJob51(null).extractJobIdsFromJson(json);
        assertEquals(List.of(300001L), ids);
    }

    @Test
    void extractJobIdsFromOtherSupportedLists() {
        Job51 job51 = newJob51(null);
        assertEquals(List.of(1L, 2L), job51.extractJobIdsFromJson("{\"data\":{\"jobList\":[{\"jobId\":1},{\"jobId\":2}]}}"));
        assertEquals(List.of(3L), job51.extractJobIdsFromJson("{\"data\":{\"list\":[{\"jobId\":3}]}}"));
        assertEquals(List.of(4L), job51.extractJobIdsFromJson("{\"data\":{\"jobs\":[{\"jobId\":4}]}}"));
        assertEquals(List.of(5L), job51.extractJobIdsFromJson("{\"resultbody\":{\"items\":[{\"jobId\":5}]}}"));
    }

    @Test
    void extractJobIdsReturnsEmptyForEmptyOrInvalidJson() {
        Job51 job51 = newJob51(null);
        assertTrue(job51.extractJobIdsFromJson(null).isEmpty());
        assertTrue(job51.extractJobIdsFromJson("").isEmpty());
        assertTrue(job51.extractJobIdsFromJson("   ").isEmpty());
        assertTrue(job51.extractJobIdsFromJson("not-a-json").isEmpty());
        assertTrue(job51.extractJobIdsFromJson("<html>访问验证</html>").isEmpty());
        assertTrue(job51.extractJobIdsFromJson("{\"data\":{}}").isEmpty());
    }

    // ==================== parseJobIdFromHref ====================

    @Test
    void parseJobIdFromHrefSupportsMultipleUrlForms() {
        Job51 job51 = newJob51(null);

        // 查询参数形式
        assertEquals(Long.valueOf(123456789L),
                job51.parseJobIdFromHref("https://we.51job.com/pc/jobdetail?jobId=123456789&foo=1"));
        // 查询参数不在首位
        assertEquals(Long.valueOf(987654321L),
                job51.parseJobIdFromHref("https://we.51job.com/pc/jobdetail?from=search&jobId=987654321"));

        // 经典 jobs.51job.com 的 xxx.html 形式
        assertEquals(Long.valueOf(98765432L),
                job51.parseJobIdFromHref("https://jobs.51job.com/shanghai/98765432.html"));
        assertEquals(Long.valueOf(87654321L),
                job51.parseJobIdFromHref("https://jobs.51job.com/shanghai-pudong/123/87654321.html?s=01"));

        // 兜底：从较长数字片段中提取
        assertEquals(Long.valueOf(12345678L),
                job51.parseJobIdFromHref("https://jobs.51job.com/job/12345678"));
    }

    @Test
    void parseJobIdFromHrefReturnsNullForInvalidInput() {
        Job51 job51 = newJob51(null);
        assertNull(job51.parseJobIdFromHref(null));
        assertNull(job51.parseJobIdFromHref(""));
        assertNull(job51.parseJobIdFromHref("   "));
        assertNull(job51.parseJobIdFromHref("https://we.51job.com/pc/search?keyword=java"));
        assertNull(job51.parseJobIdFromHref("https://jobs.51job.com/company/abc.html"));
    }

    // ==================== parseDeliveryResult ====================

    @Test
    void parseDeliveryResultParsesSuccessAndFailCounts() {
        Job51 job51 = newJob51(null);

        Job51.DeliveryResult result = job51.parseDeliveryResult("投递成功12个，未投递3个");
        assertEquals(Integer.valueOf(12), result.successNum);
        assertEquals(Integer.valueOf(3), result.failNum);
        assertEquals(Integer.valueOf(12), result.getSuccessNum());
        assertEquals(Integer.valueOf(3), result.getFailNum());
    }

    @Test
    void parseDeliveryResultHandlesSpacesAndPartialText() {
        Job51 job51 = newJob51(null);

        Job51.DeliveryResult withSpaces = job51.parseDeliveryResult("投递成功 5 个，未投递 0 个");
        assertEquals(Integer.valueOf(5), withSpaces.successNum);
        assertEquals(Integer.valueOf(0), withSpaces.failNum);

        // 仅包含成功数
        Job51.DeliveryResult successOnly = job51.parseDeliveryResult("投递成功8个");
        assertEquals(Integer.valueOf(8), successOnly.successNum);
        assertNull(successOnly.failNum);

        // 成功投递 与 投递失败 变体
        Job51.DeliveryResult variant = job51.parseDeliveryResult("成功投递7个，投递失败2个");
        assertEquals(Integer.valueOf(7), variant.successNum);
        assertEquals(Integer.valueOf(2), variant.failNum);
    }

    @Test
    void parseDeliveryResultReturnsNullFieldsWhenNoNumbers() {
        Job51 job51 = newJob51(null);

        Job51.DeliveryResult noNumber = job51.parseDeliveryResult("投递成功，请稍候");
        assertNull(noNumber.successNum);
        assertNull(noNumber.failNum);

        Job51.DeliveryResult nullInput = job51.parseDeliveryResult(null);
        assertNull(nullInput.successNum);
        assertNull(nullInput.failNum);

        Job51.DeliveryResult emptyInput = job51.parseDeliveryResult("   ");
        assertNull(emptyInput.successNum);
        assertNull(emptyInput.failNum);
    }

    // ==================== isDailyLimitMessage ====================

    @Test
    void isDailyLimitMessageMatchesDailyLimitTexts() {
        Job51 job51 = newJob51(null);

        assertTrue(job51.isDailyLimitMessage("今日投递太多，请稍后再试"));
        assertTrue(job51.isDailyLimitMessage("您今日投递太多"));
        assertTrue(job51.isDailyLimitMessage("休息一下明天再来吧"));
        assertTrue(job51.isDailyLimitMessage("今日投递已达到上限"));
        assertTrue(job51.isDailyLimitMessage("操作次数过多，请稍后重试"));
        assertTrue(job51.isDailyLimitMessage("投递已达上限"));
    }

    @Test
    void isDailyLimitMessageReturnsFalseForOtherTexts() {
        Job51 job51 = newJob51(null);

        assertFalse(job51.isDailyLimitMessage("投递成功12个，未投递3个"));
        assertFalse(job51.isDailyLimitMessage("暂无职位"));
        assertFalse(job51.isDailyLimitMessage(""));
        assertFalse(job51.isDailyLimitMessage(null));
    }

    // ==================== 可中断休眠（密集响应停止指令） ====================

    @Test
    void sleepInterruptibleMillisReturnsImmediatelyWhenStopped() throws Exception {
        Job51 job51 = newJob51(null);
        // 模拟用户已点击停止
        job51.setShouldStopCallback(() -> true);
        java.lang.reflect.Method method = Job51.class
                .getDeclaredMethod("sleepInterruptibleMillis", long.class);
        method.setAccessible(true);

        long start = System.currentTimeMillis();
        Object result = method.invoke(job51, 5000L);
        long elapsed = System.currentTimeMillis() - start;

        assertEquals(Boolean.FALSE, result, "收到停止指令时应提前返回 false");
        assertTrue(elapsed < 1000L, "停止响应耗时应小于 1 秒，实际为 " + elapsed + "ms");
    }

    @Test
    void sleepInterruptibleMillisCompletesWhenNotStopped() throws Exception {
        Job51 job51 = newJob51(null);
        job51.setShouldStopCallback(() -> false);
        java.lang.reflect.Method method = Job51.class
                .getDeclaredMethod("sleepInterruptibleMillis", long.class);
        method.setAccessible(true);

        long start = System.currentTimeMillis();
        Object result = method.invoke(job51, 300L);
        long elapsed = System.currentTimeMillis() - start;

        assertEquals(Boolean.TRUE, result, "未收到停止指令时应完整休眠并返回 true");
        assertTrue(elapsed >= 250L, "应至少休眠接近 300ms，实际为 " + elapsed + "ms");
    }

    // ==================== resolveGreetingMessage ====================

    private static AiEntity aiConfigWithIntroduce(String introduce) {
        AiEntity entity = new AiEntity();
        entity.setIntroduce(introduce);
        return entity;
    }

    @Test
    void resolveGreetingMessageSanitizesCustomSayHi() {
        Job51Config config = new Job51Config();
        // 包含首尾空白、包裹引号、换行与多余空白
        config.setSayHi("  \u201C您好，\n  期待与您沟通！\u201D  ");
        Job51 job51 = newJob51(config);

        assertEquals("您好， 期待与您沟通！", job51.resolveGreetingMessage("测试公司 | Java开发"));

        config.setSayHi("  你好  ");
        assertEquals("你好", job51.resolveGreetingMessage("测试公司 | Java开发"));
    }

    @Test
    void resolveGreetingMessageUsesSayHiDirectlyWhenAiDisabled() {
        Job51Config config = new Job51Config();
        config.setSayHi("自定义招呼语");
        config.setEnableAI(false);
        Job51 job51 = newJob51(config);
        AiService aiService = mock(AiService.class);
        job51.setAiService(aiService);

        assertEquals("自定义招呼语", job51.resolveGreetingMessage("测试公司 | Java开发"));
        // 未开启 AI 时不应触发任何 AI 调用
        verifyNoInteractions(aiService);
    }

    @Test
    void resolveGreetingMessageFallsBackToSayHiWhenAiThrows() {
        Job51Config config = new Job51Config();
        config.setSayHi("兜底招呼语");
        config.setEnableAI(true);
        Job51 job51 = newJob51(config);
        AiService aiService = mock(AiService.class);
        when(aiService.getAiConfig()).thenReturn(aiConfigWithIntroduce("8年Java后端经验"));
        when(aiService.sendRequest(anyString())).thenThrow(new RuntimeException("AI服务异常"));
        job51.setAiService(aiService);

        assertEquals("兜底招呼语", job51.resolveGreetingMessage("测试公司 | Java开发"));
    }

    @Test
    void resolveGreetingMessageFallsBackToSayHiWhenAiReturnsBlank() {
        Job51Config config = new Job51Config();
        config.setSayHi("兜底招呼语");
        config.setEnableAI(true);
        Job51 job51 = newJob51(config);
        AiService aiService = mock(AiService.class);
        when(aiService.getAiConfig()).thenReturn(aiConfigWithIntroduce("8年Java后端经验"));
        when(aiService.sendRequest(anyString())).thenReturn("   \n  ");
        job51.setAiService(aiService);

        assertEquals("兜底招呼语", job51.resolveGreetingMessage("测试公司 | Java开发"));
    }

    @Test
    void resolveGreetingMessageUsesAiGeneratedGreetingWhenEnabled() {
        Job51Config config = new Job51Config();
        config.setSayHi("参考招呼语");
        config.setEnableAI(true);
        Job51 job51 = newJob51(config);
        AiService aiService = mock(AiService.class);
        when(aiService.getAiConfig()).thenReturn(aiConfigWithIntroduce("8年Java后端经验"));
        when(aiService.sendRequest(anyString())).thenReturn("  \"您好，我有8年Java经验，期待沟通\"  ");
        job51.setAiService(aiService);

        assertEquals("您好，我有8年Java经验，期待沟通",
                job51.resolveGreetingMessage("测试公司 | Java开发"));
        verify(aiService, times(1)).sendRequest(anyString());
    }

    @Test
    void resolveGreetingMessageReturnsNullWhenSayHiBlankAndAiDisabled() {
        Job51Config config = new Job51Config();
        config.setSayHi("   ");
        config.setEnableAI(false);
        Job51 job51 = newJob51(config);

        assertNull(job51.resolveGreetingMessage("测试公司 | Java开发"));

        // sayHi 为 null 时同样返回 null
        config.setSayHi(null);
        assertNull(job51.resolveGreetingMessage("测试公司 | Java开发"));
    }

    @Test
    void resolveGreetingMessageFallsBackWhenAiIntroduceMissing() {
        Job51Config config = new Job51Config();
        config.setSayHi("自定义招呼语");
        config.setEnableAI(true);
        Job51 job51 = newJob51(config);
        AiService aiService = mock(AiService.class);
        when(aiService.getAiConfig()).thenReturn(aiConfigWithIntroduce("  "));
        job51.setAiService(aiService);

        assertEquals("自定义招呼语", job51.resolveGreetingMessage("测试公司 | Java开发"));
        verify(aiService, never()).sendRequest(anyString());
    }

    // ==================== Job51Config / Job51ConfigEntity 新字段读写 ====================

    @Test
    void job51ConfigNewFieldsPassThrough() {
        Job51Config config = new Job51Config();
        config.setSayHi("你好，期待沟通");
        config.setEnableAI(true);
        assertEquals("你好，期待沟通", config.getSayHi());
        assertTrue(config.getEnableAI());

        config.setEnableAI(false);
        assertFalse(config.getEnableAI());
    }

    @Test
    void job51ConfigEntityNewFieldsPassThrough() {
        Job51ConfigEntity entity = new Job51ConfigEntity();
        entity.setSayHi("实体招呼语");
        entity.setEnableAI(true);
        assertEquals("实体招呼语", entity.getSayHi());
        assertTrue(entity.getEnableAI());

        entity.setEnableAI(false);
        assertFalse(entity.getEnableAI());
        entity.setSayHi("");
        assertEquals("", entity.getSayHi());
    }

    @Test
    void job51ServiceLoadsAndSavesSayHiAndEnableAI() {
        Job51ConfigMapper configMapper = mock(Job51ConfigMapper.class);
        Job51Service service = new Job51Service(
                configMapper, mock(Job51OptionMapper.class), mock(Job51Mapper.class), null);

        Job51ConfigEntity entity = new Job51ConfigEntity();
        entity.setId(1L);
        entity.setSayHi("实体招呼语");
        entity.setEnableAI(true);
        when(configMapper.selectOne(any())).thenReturn(entity);

        Job51Config loaded = service.loadJob51Config();
        assertEquals("实体招呼语", loaded.getSayHi());
        assertTrue(loaded.getEnableAI());

        // enableAI 为 null 时应安全映射为 false
        entity.setEnableAI(null);
        assertFalse(service.loadJob51Config().getEnableAI());

        // updateConfig 按 ID 更新时应把 sayHi 与 enableAI 交给 Mapper 持久化
        Job51ConfigEntity patch = new Job51ConfigEntity();
        patch.setId(1L);
        patch.setSayHi("新招呼语");
        patch.setEnableAI(true);
        when(configMapper.selectById(1L)).thenReturn(patch);
        service.updateConfig(patch);
        verify(configMapper).updateById(patch);
    }

    @Test
    void job51ServiceAutoAddsSayHiAndEnableAIColumnsForLegacyDatabase(@TempDir Path directory) throws Exception {
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + directory.resolve("job51-test.db"));
        Job51Service service = new Job51Service(null, null, null, source);

        // 模拟旧库：job51_config 缺少 say_hi 与 enable_ai 列
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE job51_config (id INTEGER PRIMARY KEY, keywords TEXT, job_area TEXT, salary TEXT)");
            statement.execute("INSERT INTO job51_config (id, keywords) VALUES (1, 'Java')");
        }

        service.ensureJob51OptionTableAndData();
        // 重复执行应幂等，不因列已存在而失败
        service.ensureJob51OptionTableAndData();

        try (var connection = source.getConnection();
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT say_hi, enable_ai FROM job51_config WHERE id = 1")) {
            assertTrue(rows.next());
            assertNull(rows.getString(1));
            assertEquals(0, rows.getInt(2));
        }
    }
}
