// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.zhilian;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.goodjob.application.entity.AiEntity;
import com.goodjob.application.entity.ZhilianConfigEntity;
import com.goodjob.application.entity.ZhilianJobDataEntity;
import com.goodjob.application.mapper.ZhilianConfigMapper;
import com.goodjob.application.mapper.ZhilianJobDataMapper;
import com.goodjob.application.mapper.ZhilianOptionMapper;
import com.goodjob.application.service.AiService;
import com.goodjob.application.service.ZhilianService;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 智联投递纯逻辑与配置持久化单元测试（不启动真实浏览器，不触碰真实 db/goodjob.db）。
 */
@SuppressWarnings({"unchecked", "rawtypes"})
class ZhilianDeliveryLogicTest {

    private static ZhiLian newWorker(ZhilianConfig config, Page page) {
        ZhiLian worker = new ZhiLian(mock(ZhilianService.class));
        worker.setConfig(config);
        worker.setPage(page);
        return worker;
    }

    private static List<String> list(String... values) {
        return new ArrayList<>(Arrays.asList(values));
    }

    // ==================== URL 构建 ====================

    @Test
    void buildBaseUrlFormatsCityAndSalaryCleanly() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setCityCode("681");
        cfg.setSalary("10-20");
        ZhiLian worker = newWorker(cfg, null);

        String url = worker.buildBaseUrl(2);
        assertEquals("https://www.zhaopin.com/sou/jl681/p2?sl=10-20", url);
        assertFalse(url.contains("?&"));

        cfg.setCityCode("0");
        cfg.setSalary("不限");
        assertEquals("https://www.zhaopin.com/sou/jl0/p1", worker.buildBaseUrl(1));

        cfg.setCityCode(null);
        cfg.setSalary("0");
        assertEquals("https://www.zhaopin.com/sou/jl0/p1", worker.buildBaseUrl(0));
    }

    @Test
    void buildSearchUrlEncodesChineseKeywordAndFiltersBlank() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setCityCode("530");
        ZhiLian worker = newWorker(cfg, null);

        String url = worker.buildSearchUrl(" Java开发 ");
        assertTrue(url.startsWith("https://www.zhaopin.com/sou/jl530/p1?kw="));
        assertFalse(url.contains("Java开发"));
        assertEquals("https://www.zhaopin.com/sou/jl530/p1", worker.buildSearchUrl("   "));
    }

    // ==================== 纯函数辅助 ====================

    @Test
    void extractJobIdFromLinkSupportsCommonForms() {
        assertEquals("CC123456789J000001", ZhiLian.extractJobIdFromLink("https://www.zhaopin.com/jobdetail/CC123456789J000001.htm"));
        assertEquals("87654321", ZhiLian.extractJobIdFromLink("https://www.zhaopin.com/jobdetail/87654321.htm?ref=search"));
        assertEquals("555666", ZhiLian.extractJobIdFromLink("https://www.zhaopin.com/job?jobId=555666&a=1"));
        assertNull(ZhiLian.extractJobIdFromLink(null));
        assertNull(ZhiLian.extractJobIdFromLink("https://www.zhaopin.com/sou/"));
    }

    @Test
    void dailyLimitLoginAndAppliedTextDetection() {
        assertTrue(ZhiLian.isDailyLimitMessage("您今日的投递已达上限"));
        assertTrue(ZhiLian.isDailyLimitMessage("今日投递已达上限，请明天再来"));
        assertFalse(ZhiLian.isDailyLimitMessage("Java后端开发 15-25K"));
        assertFalse(ZhiLian.isDailyLimitMessage(null));

        assertTrue(ZhiLian.isLoginInvalidMessage("登录已失效，请重新登录"));
        assertTrue(ZhiLian.isLoginInvalidMessage("请使用APP扫码登录"));
        assertFalse(ZhiLian.isLoginInvalidMessage("负责用户登录模块开发"));
        assertTrue(ZhiLian.isLoginUrl("https://passport.zhaopin.com/login?redirect=xxx"));
        assertFalse(ZhiLian.isLoginUrl("https://www.zhaopin.com/sou/"));

        assertTrue(ZhiLian.isAlreadyAppliedText("已投递"));
        assertTrue(ZhiLian.isAlreadyAppliedText("已申请"));
        assertFalse(ZhiLian.isAlreadyAppliedText("立即投递"));
    }

    // ==================== execute / prepare ====================

    @Test
    void executeReturnsZeroWithoutNavigationWhenKeywordsInvalidOrStopped() {
        Page page = mock(Page.class);
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setKeywords(null);
        ZhiLian worker = newWorker(cfg, page);
        assertEquals(0, worker.execute());

        cfg.setKeywords(Collections.emptyList());
        assertEquals(0, worker.execute());

        cfg.setKeywords(list("", "   ", "\"\"", "“”"));
        assertEquals(0, worker.execute());
        verify(page, never()).navigate(anyString());

        cfg.setKeywords(list("Java"));
        worker.setShouldStopCallback(() -> true);
        assertEquals(0, worker.execute());
        verify(page, never()).navigate(anyString());
    }

    @Test
    void executeContinuesNextKeywordAfterNavigationFailure() {
        Page page = mock(Page.class);
        doThrow(new RuntimeException("导航失败")).when(page).navigate(anyString());
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setCityCode("0");
        cfg.setKeywords(list("Java", "Python"));
        ZhiLian worker = newWorker(cfg, page);

        assertEquals(0, worker.execute());
        verify(page, times(2)).navigate(anyString());
    }

    @Test
    void prepareResetsRuntimeStateAndResultList() {
        Page page = mock(Page.class);
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setCityCode("681");
        cfg.setCityName("福州市");
        ZhiLian worker = newWorker(cfg, page);
        worker.getResultList().add(new com.goodjob.worker.utils.Job());

        worker.prepare();
        assertTrue(worker.getResultList().isEmpty());
        assertFalse(worker.isReachedDailyLimit());
        assertFalse(worker.isLoginInvalid());
        assertNotNull(worker.getResultList());
        worker.prepare();
    }

    // ==================== 招呼语与 AI 决策 ====================

    private static AiEntity aiConfigWithIntroduce(String introduce) {
        AiEntity entity = new AiEntity();
        entity.setIntroduce(introduce);
        return entity;
    }

    @Test
    void resolveGreetingSanitizesSayHiAndSkipsAiWhenDisabled() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setSayHi("  “您好，\n 期待与您沟通！”  ");
        cfg.setEnableAI(false);
        ZhiLian worker = newWorker(cfg, null);
        AiService aiService = mock(AiService.class);
        worker.setAiService(aiService);

        assertEquals("您好， 期待与您沟通！", worker.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));
        verifyNoInteractions(aiService);

        cfg.setSayHi("   ");
        assertNull(worker.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));
    }

    @Test
    void resolveGreetingUsesAiResultAndFallsBackOnExceptionOrBlank() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setSayHi("兜底招呼语");
        cfg.setEnableAI(true);
        ZhiLian worker = newWorker(cfg, null);
        AiService aiService = mock(AiService.class);
        worker.setAiService(aiService);

        when(aiService.getAiConfig()).thenReturn(aiConfigWithIntroduce("8年Java后端经验"));
        when(aiService.sendRequest(anyString())).thenReturn("  \"您好，我有8年Java经验\"  ");
        assertEquals("您好，我有8年Java经验", worker.resolveGreetingMessage("Java开发", "测试公司", "20-30K", "负责后端开发"));

        when(aiService.sendRequest(anyString())).thenReturn("  \n ");
        assertEquals("兜底招呼语", worker.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));

        when(aiService.sendRequest(anyString())).thenThrow(new RuntimeException("AI异常"));
        assertEquals("兜底招呼语", worker.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));

        when(aiService.getAiConfig()).thenReturn(aiConfigWithIntroduce("  "));
        assertEquals("兜底招呼语", worker.resolveGreetingMessage("Java开发", "测试公司", "20-30K"));
    }

    @Test
    void aiFalseRejectSkipsJobWithoutFallbackGreeting() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setSayHi("兜底招呼语");
        cfg.setEnableAI(true);
        ZhiLian worker = newWorker(cfg, null);
        AiService aiService = mock(AiService.class);
        worker.setAiService(aiService);

        when(aiService.getAiConfig()).thenReturn(aiConfigWithIntroduce("Java后端经验"));
        when(aiService.sendRequest(anyString())).thenReturn("\"false\"");

        assertNull(worker.resolveGreetingMessage("挖掘机司机", "某公司", "8-10K"));
        assertTrue(worker.isLastAiRejected());
        assertTrue(worker.resolveGreetingDecision("挖掘机司机", "某公司", "8-10K", null).skip());
        assertFalse(ZhiLian.isAiRejectResponse("false 并补充说明这不是单纯false而是false岗位描述长句"));
    }

    // ==================== parseSalary 与统计 ====================

    @Test
    void parseSalarySupportsZhilianFormats() {
        assertEquals(15.0, ZhilianService.parseSalary("10-20K").medianK, 0.001);
        assertEquals(15.0, ZhilianService.parseSalary("10k-20k").medianK, 0.001);
        assertEquals(12.5, ZhilianService.parseSalary("1万-1.5万").medianK, 0.001);
        assertEquals(12.5, ZhilianService.parseSalary("1-1.5万/月").medianK, 0.001);
        assertEquals(10.0, ZhilianService.parseSalary("8千-1.2万").medianK, 0.001);

        ZhilianService.SalaryInfo bonus = ZhilianService.parseSalary("15-25K·14薪");
        assertEquals(14, bonus.months);
        assertEquals(20.0, bonus.medianK, 0.001);
        assertEquals(280000L, bonus.annualTotal);

        assertEquals(200 * 21.75 / 1000.0, ZhilianService.parseSalary("200元/天").medianK, 0.01);
        assertEquals(16.67, ZhilianService.parseSalary("15-25万/年").medianK, 0.01);
        assertEquals(15.0, ZhilianService.parseSalary("10000-20000元/月").medianK, 0.001);
        assertEquals(30.0, ZhilianService.parseSalary("30K·15薪").medianK, 0.001);
        assertNull(ZhilianService.parseSalary("薪资面议"));
        assertNull(ZhilianService.parseSalary(""));
        assertNull(ZhilianService.parseSalary(null));
    }

    @Test
    @SuppressWarnings("unchecked")
    void statsAggregateFourDeliveryStatusesAndSalary() {
        ZhilianJobDataMapper dataMapper = mock(ZhilianJobDataMapper.class);
        List<ZhilianJobDataEntity> rows = new ArrayList<>();
        String[] statuses = {"已投递", "未投递", "已过滤", "投递失败"};
        for (int i = 0; i < statuses.length; i++) {
            ZhilianJobDataEntity e = new ZhilianJobDataEntity();
            e.setCompanyName("公司" + i);
            e.setJobTitle("岗位" + i);
            e.setDeliveryStatus(statuses[i]);
            e.setSalary(i == 3 ? "面议" : "10-20K");
            rows.add(e);
        }
        when(dataMapper.selectList(any())).thenReturn(rows);
        ZhilianService service = new ZhilianService(null, null, dataMapper, null);

        ZhilianService.StatsResponse stats = service.getZhilianStats(null, null, null, null, null, null, null);
        assertEquals(4, stats.kpi.total);
        assertEquals(1, stats.kpi.delivered);
        assertEquals(1, stats.kpi.pending);
        assertEquals(1, stats.kpi.filtered);
        assertEquals(1, stats.kpi.failed);
        assertEquals(15.0, stats.kpi.avgMonthlyK, 0.001);
        long bucketSum = stats.charts.salaryBuckets.stream().mapToLong(b -> b.value).sum();
        assertEquals(3, bucketSum);
    }

    @Test
    @SuppressWarnings("unchecked")
    void responseListenerFiltersBeforeReadingBodyAndUnregistersOnExecuteEnd() {
        Page page = mock(Page.class);
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setKeywords(Collections.emptyList());
        ZhiLian worker = newWorker(cfg, page);

        worker.prepare();
        ArgumentCaptor<java.util.function.Consumer<com.microsoft.playwright.Response>> captor =
                ArgumentCaptor.forClass(java.util.function.Consumer.class);
        verify(page, times(1)).onResponse(captor.capture());
        java.util.function.Consumer<com.microsoft.playwright.Response> listener = captor.getValue();

        com.microsoft.playwright.Response imageResp = mock(com.microsoft.playwright.Response.class);
        when(imageResp.url()).thenReturn("https://img.zhaopin.com/logo.png");
        when(imageResp.status()).thenReturn(200);
        when(imageResp.headers()).thenReturn(java.util.Map.of("Content-Type", "image/png"));
        listener.accept(imageResp);
        verify(imageResp, never()).text();

        com.microsoft.playwright.Response redirectResp = mock(com.microsoft.playwright.Response.class);
        when(redirectResp.url()).thenReturn("https://www.zhaopin.com/sou/");
        when(redirectResp.status()).thenReturn(302);
        when(redirectResp.headers()).thenReturn(java.util.Map.of("content-type", "application/json"));
        listener.accept(redirectResp);
        verify(redirectResp, never()).text();

        com.microsoft.playwright.Response otherDomainResp = mock(com.microsoft.playwright.Response.class);
        when(otherDomainResp.url()).thenReturn("https://other.com/api");
        when(otherDomainResp.status()).thenReturn(200);
        when(otherDomainResp.headers()).thenReturn(java.util.Map.of("content-type", "application/json"));
        listener.accept(otherDomainResp);
        verify(otherDomainResp, never()).text();

        com.microsoft.playwright.Response jsonResp = mock(com.microsoft.playwright.Response.class);
        when(jsonResp.url()).thenReturn("https://fe-api.zhaopin.com/c/i/sou");
        when(jsonResp.status()).thenReturn(200);
        when(jsonResp.headers()).thenReturn(java.util.Map.of("content-type", "application/json; charset=utf-8"));
        when(jsonResp.text()).thenReturn("{\"data\":{\"results\":[{\"jobNumber\":\"123456\",\"jobName\":\"Java\"}]}}");
        listener.accept(jsonResp);
        verify(jsonResp, times(1)).text();

        // execute 结束（含提前返回分支）应解除监听
        assertEquals(0, worker.execute());
        verify(page, times(1)).offResponse(listener);

        // 再次 prepare + execute 不会叠加旧监听，且再次正确解绑
        worker.prepare();
        verify(page, times(2)).onResponse(any());
        assertEquals(0, worker.execute());
        verify(page, times(2)).offResponse(any());
    }

    @Test
    void refreshConfigClearsAllowedCityWhenLatestCityEmptyOrUnlimited() throws Exception {
        Page page = mock(Page.class);
        ZhilianConfig initial = new ZhilianConfig();
        initial.setCityName("福州市");
        ZhiLian worker = newWorker(initial, page);
        worker.prepare();

        java.lang.reflect.Field cityField = ZhiLian.class.getDeclaredField("allowedCityName");
        cityField.setAccessible(true);
        assertEquals("福州", cityField.get(worker));

        com.goodjob.application.service.ConfigService configService = mock(com.goodjob.application.service.ConfigService.class);
        worker.setConfigService(configService);
        java.lang.reflect.Method refreshMethod = ZhiLian.class.getDeclaredMethod("refreshConfigIfAvailable");
        refreshMethod.setAccessible(true);

        for (String unlimitedCity : new String[]{"", "   ", null, "全国", "全国（不限）", "不限"}) {
            cityField.set(worker, "福州");
            ZhilianConfig latest = new ZhilianConfig();
            latest.setCityName(unlimitedCity);
            when(configService.getZhilianConfig()).thenReturn(latest);
            refreshMethod.invoke(worker);
            assertNull(cityField.get(worker), "cityName=" + unlimitedCity);
        }

        ZhilianConfig beijing = new ZhilianConfig();
        beijing.setCityName("北京市");
        when(configService.getZhilianConfig()).thenReturn(beijing);
        refreshMethod.invoke(worker);
        assertEquals("北京", cityField.get(worker));
    }

    // ==================== 配置加载与保存 ====================

    @Test
    void loadZhilianConfigMapsAllFieldsAndCityFallbacks() {
        ZhilianConfigMapper configMapper = mock(ZhilianConfigMapper.class);
        ZhilianOptionMapper optionMapper = mock(ZhilianOptionMapper.class);
        when(optionMapper.selectOne(any())).thenReturn(null);
        ZhilianService service = new ZhilianService(configMapper, optionMapper, null, null);

        ZhilianConfigEntity entity = new ZhilianConfigEntity();
        entity.setKeywords("[\"Java\",\"后端开发\"]");
        entity.setCityCode(" 福州市 ");
        entity.setSalary("15-25");
        entity.setExperience("1-3年,3-5年");
        entity.setDegree("本科");
        entity.setIndustry("互联网");
        entity.setScale("100-499人");
        entity.setExpectedSalary("10-25");
        entity.setBlackCompanies("黑名单A");
        entity.setBlackRecruiters("黑名单HR");
        entity.setBlackJobs("外包");
        entity.setSayHi("你好，期待沟通");
        entity.setEnableAI(true);
        when(configMapper.selectOne(any())).thenReturn(entity);

        ZhilianConfig loaded = service.loadZhilianConfig();
        assertEquals(List.of("Java", "后端开发"), loaded.getKeywords());
        assertEquals("681", loaded.getCityCode());
        assertEquals("福州", loaded.getCityName());
        assertEquals("15-25", loaded.getSalary());
        assertEquals("1-3年,3-5年", loaded.getExperience());
        assertEquals("本科", loaded.getDegree());
        assertEquals("互联网", loaded.getIndustry());
        assertEquals("100-499人", loaded.getScale());
        assertEquals("10-25", loaded.getExpectedSalary());
        assertEquals("黑名单A", loaded.getBlackCompanies());
        assertEquals("黑名单HR", loaded.getBlackRecruiters());
        assertEquals("外包", loaded.getBlackJobs());
        assertEquals("你好，期待沟通", loaded.getSayHi());
        assertTrue(loaded.getEnableAI());

        // 纯数字编码 530 反查城市名（数据库无记录时用内置表兜底为北京）
        entity.setCityCode("530");
        assertEquals("北京", service.loadZhilianConfig().getCityName());

        // 直接填编码 765 -> 深圳
        entity.setCityCode("765");
        assertEquals("765", service.loadZhilianConfig().getCityCode());

        entity.setEnableAI(null);
        assertFalse(service.loadZhilianConfig().getEnableAI());
    }

    @Test
    void saveOrUpdateFirstSelectiveClearsTextWithEmptyStringAndSavesEnableAI() {
        ZhilianConfigMapper configMapper = mock(ZhilianConfigMapper.class);
        ZhilianService service = new ZhilianService(configMapper, mock(ZhilianOptionMapper.class), null, null);

        ZhilianConfigEntity existing = new ZhilianConfigEntity();
        existing.setId(9L);
        existing.setKeywords("旧关键词");
        existing.setSayHi("旧招呼语");
        existing.setExpectedSalary("10-20");
        existing.setBlackCompanies("旧黑名单");
        existing.setEnableAI(true);
        when(configMapper.selectOne(any())).thenReturn(existing);

        ZhilianConfigEntity patch = new ZhilianConfigEntity();
        patch.setSayHi("");           // 空字符串允许清空
        patch.setExpectedSalary("");  // 清空期望薪资
        patch.setBlackCompanies("");  // 清空黑名单
        patch.setEnableAI(false);     // 布尔 false 必须保存

        ZhilianConfigEntity result = service.saveOrUpdateFirstSelective(patch);
        assertSame(existing, result);
        assertEquals("", existing.getSayHi());
        assertEquals("", existing.getExpectedSalary());
        assertEquals("", existing.getBlackCompanies());
        assertEquals(Boolean.FALSE, existing.getEnableAI());
        assertEquals("旧关键词", existing.getKeywords(), "未传字段保持原值");

        ArgumentCaptor<ZhilianConfigEntity> captor = ArgumentCaptor.forClass(ZhilianConfigEntity.class);
        verify(configMapper).updateById(captor.capture());
        assertEquals("", captor.getValue().getSayHi());
        assertEquals(Boolean.FALSE, captor.getValue().getEnableAI());
    }

    @Test
    void zhilianConfigAcceptsBothStringAndCollectionFilters() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setExperience(Arrays.asList("1-3年", "3-5年"));
        cfg.setBlackCompanies("公司A,公司B");
        cfg.setBlackJobs(Collections.emptyList());
        assertEquals("1-3年,3-5年", cfg.getExperience());
        assertEquals("公司A,公司B", cfg.getBlackCompanies());
        assertEquals("", cfg.getBlackJobs());
        cfg.setExperience(null);
        assertNull(cfg.getExperience());
    }

    // ==================== 临时库旧表迁移测试 ====================

    @Test
    void legacyTablesMigrateSmoothlyOnTempDatabase(@TempDir Path tempDir) throws Exception {
        SQLiteDataSource source = new SQLiteDataSource();
        Path dbFile = tempDir.resolve("zhilian-migration-test.db");
        source.setUrl("jdbc:sqlite:" + dbFile.toAbsolutePath());

        try (Connection conn = source.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE zhilian_config (id INTEGER PRIMARY KEY AUTOINCREMENT, keywords TEXT, city_code TEXT, salary TEXT)");
            stmt.execute("INSERT INTO zhilian_config (id, keywords, city_code) VALUES (1, 'Java', '福州')");
            stmt.execute("CREATE TABLE zhilian_data (id INTEGER PRIMARY KEY AUTOINCREMENT, job_id TEXT, job_title TEXT, delivery_status TEXT)");
            stmt.execute("CREATE TABLE zhilian_option (id INTEGER PRIMARY KEY AUTOINCREMENT, type TEXT, name TEXT, code TEXT, sort_order INTEGER, created_at DATETIME, updated_at DATETIME)");
            stmt.execute("INSERT INTO zhilian_option (type, name, code, sort_order) VALUES ('city', '福州', '999', 1)");
        }

        ZhilianService service = new ZhilianService(null, null, null, source);
        service.ensureZhilianDataTableExists();
        // 重复执行验证幂等
        service.ensureZhilianDataTableExists();

        try (Connection conn = source.getConnection(); Statement stmt = conn.createStatement()) {
            try (var rs = stmt.executeQuery("SELECT keywords, experience, expected_salary, say_hi, enable_ai FROM zhilian_config WHERE id = 1")) {
                assertTrue(rs.next());
                assertEquals("Java", rs.getString("keywords"));
                assertEquals(0, rs.getInt("enable_ai"));
            }
            try (var rs = stmt.executeQuery("SELECT industry, company_scale, hr_name, hr_title FROM zhilian_data LIMIT 1")) {
                assertFalse(rs.next()); // 表结构存在即可正常查询新列
            }
            try (var rs = stmt.executeQuery("SELECT code FROM zhilian_option WHERE type='city' AND name='福州'")) {
                assertTrue(rs.next());
                assertEquals("999", rs.getString(1), "已有城市编码不被种子覆盖");
            }
            try (var rs = stmt.executeQuery("SELECT code FROM zhilian_option WHERE type='city' AND name='北京'")) {
                assertTrue(rs.next());
                assertEquals("530", rs.getString(1));
            }
        }
    }

    @Test
    void statusMarkAndDeliveredQueryMethodsUseMapper(@TempDir Path ignored) {
        ZhilianJobDataMapper dataMapper = mock(ZhilianJobDataMapper.class);
        ZhilianService service = new ZhilianService(mock(ZhilianConfigMapper.class), mock(ZhilianOptionMapper.class), dataMapper, null);

        service.markFilteredByJobId("J1");
        service.markFailedByJobId("J2");
        service.markFilteredByTitleAndCompany("T", "C");
        service.markFailedByTitleAndCompany("T2", "C2");
        verify(dataMapper, times(4)).update(any(ZhilianJobDataEntity.class), any(UpdateWrapper.class));

        ZhilianJobDataEntity delivered = new ZhilianJobDataEntity();
        delivered.setDeliveryStatus("已投递");
        when(dataMapper.selectOne(any())).thenReturn(delivered);
        assertTrue(service.isDeliveredByJobId("J1"));

        delivered.setDeliveryStatus("已过滤");
        assertFalse(service.isDeliveredByJobId("J1"));
        assertFalse(service.isDeliveredByJobId(""));
    }
}
