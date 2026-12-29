// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.job51;

import com.goodjob.application.entity.Job51ConfigEntity;
import com.goodjob.application.mapper.Job51ConfigMapper;
import com.goodjob.application.mapper.Job51Mapper;
import com.goodjob.application.mapper.Job51OptionMapper;
import com.goodjob.application.service.Job51Service;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 51job 本地强过滤器单元测试（纯 JUnit，不依赖浏览器与网络）
 */
class Job51JobFilterTest {

    private static List<String> list(String... values) {
        return Arrays.asList(values);
    }

    /** 构造一个默认全部通过的岗位快照 */
    private static Job51JobFilter.Job51JobSnapshot job() {
        Job51JobFilter.Job51JobSnapshot job = new Job51JobFilter.Job51JobSnapshot();
        job.setJobId(1001L);
        job.setJobTitle("Java开发工程师");
        job.setCompanyName("示例科技有限公司");
        job.setSalaryText("15-25K");
        job.setExperience("1-3年");
        job.setDegree("本科");
        job.setIndustry("互联网/电子商务");
        job.setCompanySize("1000-5000人");
        job.setHrName("王小明");
        job.setHrTitle("招聘经理");
        return job;
    }

    // ==================== 黑名单过滤 ====================

    @Test
    void companyBlacklistMatchesIgnoringCaseAndWhitespace() {
        Job51Config config = new Job51Config();
        config.setBlackCompanies(list("  示例科技  "));

        Job51JobFilter.FilterResult result = Job51JobFilter.filter(job(), config);
        assertFalse(result.isPassed());
        assertEquals(Job51JobFilter.CATEGORY_COMPANY_BLACKLIST, result.getCategory());
        assertTrue(result.getReason().contains("示例科技"));

        // 大小写与空白不敏感
        Job51Config enConfig = new Job51Config();
        enConfig.setBlackCompanies(list("  acme  "));
        Job51JobFilter.Job51JobSnapshot enJob = job();
        enJob.setCompanyName("上海 ACME Technology");
        assertFalse(Job51JobFilter.filter(enJob, enConfig).isPassed());
    }

    @Test
    void recruiterBlacklistMatchesNameAndTitle() {
        Job51Config byName = new Job51Config();
        byName.setBlackRecruiters(list(" 王小明 "));
        Job51JobFilter.FilterResult nameResult = Job51JobFilter.filter(job(), byName);
        assertFalse(nameResult.isPassed());
        assertEquals(Job51JobFilter.CATEGORY_RECRUITER_BLACKLIST, nameResult.getCategory());

        Job51Config byTitle = new Job51Config();
        byTitle.setBlackRecruiters(list("外包招聘"));
        Job51JobFilter.Job51JobSnapshot job = job();
        job.setHrTitle("外包招聘经理");
        Job51JobFilter.FilterResult titleResult = Job51JobFilter.filter(job, byTitle);
        assertFalse(titleResult.isPassed());
        assertEquals(Job51JobFilter.CATEGORY_RECRUITER_BLACKLIST, titleResult.getCategory());
    }

    @Test
    void jobBlacklistMatchesIgnoringCaseAndSpaces() {
        Job51Config config = new Job51Config();
        config.setBlackJobs(list(" java "));

        Job51JobFilter.Job51JobSnapshot job = job();
        job.setJobTitle("高级 Java 工程师");
        Job51JobFilter.FilterResult result = Job51JobFilter.filter(job, config);
        assertFalse(result.isPassed());
        assertEquals(Job51JobFilter.CATEGORY_JOB_BLACKLIST, result.getCategory());
    }

    // ==================== 经验 / 学历 / 行业 / 规模过滤 ====================

    @Test
    void experienceFilterMatchesConfiguredBands() {
        Job51Config config = new Job51Config();
        config.setExperience(list("1-3年", "3-5年"));

        Job51JobFilter.Job51JobSnapshot job = job();
        job.setExperience("1-3年");
        assertTrue(Job51JobFilter.filter(job, config).isPassed());

        job.setExperience("5-10年");
        Job51JobFilter.FilterResult rejected = Job51JobFilter.filter(job, config);
        assertFalse(rejected.isPassed());
        assertEquals(Job51JobFilter.CATEGORY_EXPERIENCE, rejected.getCategory());
    }

    @Test
    void experienceUnrestrictedOrBlankAlwaysPasses() {
        List<String> configured = list("1-3年", "3-5年");
        // 岗位经验为空、不限、无需经验、不要求时直接放行
        assertTrue(Job51JobFilter.isExperienceAccepted(null, configured));
        assertTrue(Job51JobFilter.isExperienceAccepted("", configured));
        assertTrue(Job51JobFilter.isExperienceAccepted("   ", configured));
        assertTrue(Job51JobFilter.isExperienceAccepted("经验不限", configured));
        assertTrue(Job51JobFilter.isExperienceAccepted("不限", configured));
        assertTrue(Job51JobFilter.isExperienceAccepted("无需经验", configured));
        assertTrue(Job51JobFilter.isExperienceAccepted("不要求", configured));

        Job51Config config = new Job51Config();
        config.setExperience(configured);
        Job51JobFilter.Job51JobSnapshot job = job();
        job.setExperience("经验不限");
        assertTrue(Job51JobFilter.filter(job, config).isPassed());
        job.setExperience("无需经验");
        assertTrue(Job51JobFilter.filter(job, config).isPassed());
        job.setExperience(null);
        assertTrue(Job51JobFilter.filter(job, config).isPassed());
    }

    @Test
    void experienceUsesHalfOpenIntervalIntersection() {
        List<String> configured = list("1-3年", "3-5年");
        // 2年以上 [2,99) 与 1-3年/3-5年 有交集 -> 放行
        assertTrue(Job51JobFilter.isExperienceAccepted("2年以上", configured));
        // 3-6年 [3,6) 与 3-5年 [3,5) 有交集 -> 放行
        assertTrue(Job51JobFilter.isExperienceAccepted("3-6年", configured));
        assertTrue(Job51JobFilter.isExperienceAccepted("2-10年", configured));
        assertTrue(Job51JobFilter.isExperienceAccepted("2年经验", configured));
        // 5年以上 [5,99) 与 [1,3)/[3,5) 无正长度交集 -> 拦截
        assertFalse(Job51JobFilter.isExperienceAccepted("5年以上", configured));
        // 5-10年 [5,10) 无交集 -> 拦截
        assertFalse(Job51JobFilter.isExperienceAccepted("5-10年", configured));
        // 8年以上 [8,99) 无交集 -> 拦截
        assertFalse(Job51JobFilter.isExperienceAccepted("8年以上", configured));
        assertFalse(Job51JobFilter.isExperienceAccepted("10年以上", configured));
        assertFalse(Job51JobFilter.isExperienceAccepted("1年以内", configured));
        assertFalse(Job51JobFilter.isExperienceAccepted("在校生/应届生", configured));

        // 用户选 1-3年,3-5年 时 2年以上 / 3-6年 通过过滤入口放行
        Job51Config config = new Job51Config();
        config.setExperience(configured);
        Job51JobFilter.Job51JobSnapshot job = job();
        job.setExperience("2年以上");
        assertTrue(Job51JobFilter.filter(job, config).isPassed());
        job.setExperience("3-6年");
        assertTrue(Job51JobFilter.filter(job, config).isPassed());
        job.setExperience("5年以上");
        Job51JobFilter.FilterResult rejected = Job51JobFilter.filter(job, config);
        assertFalse(rejected.isPassed());
        assertEquals(Job51JobFilter.CATEGORY_EXPERIENCE, rejected.getCategory());
    }

    @Test
    void experienceSupportsCommonLabels() {
        assertTrue(Job51JobFilter.isExperienceAccepted("无需经验", list("无需经验")));
        assertTrue(Job51JobFilter.isExperienceAccepted("经验不限", list("经验不限")));
        assertTrue(Job51JobFilter.isExperienceAccepted("在校生/应届生", list("在校生/应届生")));
        assertTrue(Job51JobFilter.isExperienceAccepted("应届生", list("在校生")));
        assertTrue(Job51JobFilter.isExperienceAccepted("1年以内", list("1年以下")));
        assertTrue(Job51JobFilter.isExperienceAccepted("10年以上", list("10年以上")));
        assertFalse(Job51JobFilter.isExperienceAccepted("1-3年", list("3-5年")));
        // 配置“不限”表示不限制
        assertTrue(Job51JobFilter.isExperienceAccepted("10年以上", list("不限")));
    }

    @Test
    void degreeFilterMatchesConcreteDegrees() {
        Job51Config config = new Job51Config();
        config.setDegree(list("本科", "硕士"));

        Job51JobFilter.Job51JobSnapshot job = job();
        job.setDegree("本科及以上");
        assertTrue(Job51JobFilter.filter(job, config).isPassed());

        job.setDegree("大专");
        Job51JobFilter.FilterResult rejected = Job51JobFilter.filter(job, config);
        assertFalse(rejected.isPassed());
        assertEquals(Job51JobFilter.CATEGORY_DEGREE, rejected.getCategory());

        // 学历不限配置不限制
        config.setDegree(list("学历不限"));
        assertTrue(Job51JobFilter.filter(job, config).isPassed());
    }

    @Test
    void degreeUnrestrictedOrBlankAlwaysPassesAndCommonVariantsMatch() {
        Job51Config config = new Job51Config();
        config.setDegree(list("本科", "硕士"));

        // 岗位学历为空、学历不限、不要求时直接放行
        Job51JobFilter.Job51JobSnapshot job = job();
        job.setDegree(null);
        assertTrue(Job51JobFilter.filter(job, config).isPassed());
        job.setDegree("");
        assertTrue(Job51JobFilter.filter(job, config).isPassed());
        job.setDegree("学历不限");
        assertTrue(Job51JobFilter.filter(job, config).isPassed());
        job.setDegree("不限");
        assertTrue(Job51JobFilter.filter(job, config).isPassed());
        job.setDegree("不要求");
        assertTrue(Job51JobFilter.filter(job, config).isPassed());

        // 常见写法兼容：统招本科 / 本科及以上
        job.setDegree("统招本科");
        assertTrue(Job51JobFilter.filter(job, config).isPassed());
        job.setDegree("本科及以上");
        assertTrue(Job51JobFilter.filter(job, config).isPassed());

        // 大专及以上按大专处理，配置仅本科/硕士时拦截
        job.setDegree("大专及以上");
        Job51JobFilter.FilterResult rejected = Job51JobFilter.filter(job, config);
        assertFalse(rejected.isPassed());
        assertEquals(Job51JobFilter.CATEGORY_DEGREE, rejected.getCategory());

        // 配置包含大专时，“大专及以上”应放行
        config.setDegree(list("大专"));
        assertTrue(Job51JobFilter.filter(job, config).isPassed());
    }

    @Test
    void industryAndScaleFiltersMatchText() {
        Job51Config config = new Job51Config();
        config.setIndustry(list("互联网"));
        config.setScale(list("1000-5000人"));

        assertTrue(Job51JobFilter.filter(job(), config).isPassed());

        Job51JobFilter.Job51JobSnapshot wrongIndustry = job();
        wrongIndustry.setIndustry("机械/制造");
        Job51JobFilter.FilterResult industryRejected = Job51JobFilter.filter(wrongIndustry, config);
        assertFalse(industryRejected.isPassed());
        assertEquals(Job51JobFilter.CATEGORY_INDUSTRY, industryRejected.getCategory());

        Job51JobFilter.Job51JobSnapshot wrongScale = job();
        wrongScale.setCompanySize("20-99人");
        Job51JobFilter.FilterResult scaleRejected = Job51JobFilter.filter(wrongScale, config);
        assertFalse(scaleRejected.isPassed());
        assertEquals(Job51JobFilter.CATEGORY_SCALE, scaleRejected.getCategory());
    }

    // ==================== 薪资解析与区间匹配 ====================

    @Test
    void parses51jobSalaryFormatsToMonthlyK() {
        Job51JobFilter.SalaryRange wanPerMonth = Job51JobFilter.parseJobSalary("1-1.5万/月");
        assertNotNull(wanPerMonth);
        assertEquals(10.0, wanPerMonth.minK(), 0.001);
        assertEquals(15.0, wanPerMonth.maxK(), 0.001);

        Job51JobFilter.SalaryRange wanWithBonus = Job51JobFilter.parseJobSalary("1.5-2.5万·14薪");
        assertNotNull(wanWithBonus);
        assertEquals(15.0, wanWithBonus.minK(), 0.001);
        assertEquals(25.0, wanWithBonus.maxK(), 0.001);

        Job51JobFilter.SalaryRange annual = Job51JobFilter.parseJobSalary("18-24万/年");
        assertNotNull(annual);
        assertEquals(15.0, annual.minK(), 0.001);
        assertEquals(20.0, annual.maxK(), 0.001);

        Job51JobFilter.SalaryRange qianPerMonth = Job51JobFilter.parseJobSalary("8-12千/月");
        assertNotNull(qianPerMonth);
        assertEquals(8.0, qianPerMonth.minK(), 0.001);
        assertEquals(12.0, qianPerMonth.maxK(), 0.001);

        Job51JobFilter.SalaryRange kText = Job51JobFilter.parseJobSalary("15-25K");
        assertNotNull(kText);
        assertEquals(15.0, kText.minK(), 0.001);
        assertEquals(25.0, kText.maxK(), 0.001);

        Job51JobFilter.SalaryRange perDay = Job51JobFilter.parseJobSalary("200元/天");
        assertNotNull(perDay);
        assertEquals(200 * 21.75 / 1000.0, perDay.minK(), 0.001);
        assertEquals(200 * 21.75 / 1000.0, perDay.maxK(), 0.001);

        // 面议无法折算为区间
        assertNull(Job51JobFilter.parseJobSalary("面议"));
        assertNull(Job51JobFilter.parseJobSalary(""));
    }

    @Test
    void expectedSalaryUsesIntervalIntersection() {
        // 期望 10-25K：1-1.5万/月(10-15) 有交集
        assertTrue(Job51JobFilter.isSalaryAccepted("1-1.5万/月", "10-25"));
        // 18-24万/年(15-20) 有交集
        assertTrue(Job51JobFilter.isSalaryAccepted("18-24万/年", "10-25"));
        // 8-12千/月(8-12) 与 10-25 有交集
        assertTrue(Job51JobFilter.isSalaryAccepted("8-12千/月", "10-25"));
        // 200元/天(约4.35K) 与 10-25 无交集
        assertFalse(Job51JobFilter.isSalaryAccepted("200元/天", "10-25"));
        // 面议在配置具体区间时拦截
        assertFalse(Job51JobFilter.isSalaryAccepted("面议", "10-25"));
        // 15-25K 与 30-40 无交集
        assertFalse(Job51JobFilter.isSalaryAccepted("15-25K", "30-40"));

        Job51Config config = new Job51Config();
        config.setExpectedSalary("10-25");
        Job51JobFilter.Job51JobSnapshot job = job();
        job.setSalaryText("200元/天");
        Job51JobFilter.FilterResult rejected = Job51JobFilter.filter(job, config);
        assertFalse(rejected.isPassed());
        assertEquals(Job51JobFilter.CATEGORY_SALARY, rejected.getCategory());
    }

    @Test
    void salaryTiersFilterWhenExpectedSalaryIsEmpty() {
        Job51Config config = new Job51Config();
        // 51job 唯一薪资档位：07=10-15K，08=15-20K，合并覆盖 10-20K
        config.setSalary(list("07", "08"));
        assertNull(config.getExpectedSalary());

        // 1.2-1.8万/月 = 12-18K，与 10-20K 有交集 -> 放行
        Job51JobFilter.Job51JobSnapshot job = job();
        job.setSalaryText("1.2-1.8万/月");
        assertTrue(Job51JobFilter.filter(job, config).isPassed());

        // 25-35K 与 10-20K 无交集 -> 拦截
        job.setSalaryText("25-35K");
        Job51JobFilter.FilterResult rejected = Job51JobFilter.filter(job, config);
        assertFalse(rejected.isPassed());
        assertEquals(Job51JobFilter.CATEGORY_SALARY, rejected.getCategory());

        // 中文档位名与编码等价
        Job51Config chineseTierConfig = new Job51Config();
        chineseTierConfig.setSalary(list("1-1.5万", "1.5-2万"));
        job.setSalaryText("1.2-1.8万/月");
        assertTrue(Job51JobFilter.filter(job, chineseTierConfig).isPassed());
        job.setSalaryText("25-35K");
        assertFalse(Job51JobFilter.filter(job, chineseTierConfig).isPassed());

        // 档位为 0/不限 或为空时不限制薪资
        Job51Config unlimited = new Job51Config();
        unlimited.setSalary(list("0"));
        job.setSalaryText("25-35K");
        assertTrue(Job51JobFilter.filter(job, unlimited).isPassed());
        unlimited.setSalary(list());
        assertTrue(Job51JobFilter.filter(job, unlimited).isPassed());
    }

    @Test
    void salaryTierMappingCoversAllCodes() {
        assertEquals(0.0, Job51JobFilter.parseSalaryTier("01").minK(), 0.001);
        assertEquals(2.0, Job51JobFilter.parseSalaryTier("01").maxK(), 0.001);
        assertEquals(10.0, Job51JobFilter.parseSalaryTier("07").minK(), 0.001);
        assertEquals(15.0, Job51JobFilter.parseSalaryTier("07").maxK(), 0.001);
        assertEquals(15.0, Job51JobFilter.parseSalaryTier("08").minK(), 0.001);
        assertEquals(20.0, Job51JobFilter.parseSalaryTier("08").maxK(), 0.001);
        assertEquals(50.0, Job51JobFilter.parseSalaryTier("12").minK(), 0.001);
        assertEquals(999.0, Job51JobFilter.parseSalaryTier("12").maxK(), 0.001);
        // 中文档位名
        assertEquals(0.0, Job51JobFilter.parseSalaryTier("2千以下").minK(), 0.001);
        assertEquals(2.0, Job51JobFilter.parseSalaryTier("2千以下").maxK(), 0.001);
        assertEquals(8.0, Job51JobFilter.parseSalaryTier("0.8-1万").minK(), 0.001);
        assertEquals(10.0, Job51JobFilter.parseSalaryTier("0.8-1万").maxK(), 0.001);
        assertEquals(50.0, Job51JobFilter.parseSalaryTier("5万以上").minK(), 0.001);
        // 0/不限 返回 null
        assertNull(Job51JobFilter.parseSalaryTier("0"));
        assertNull(Job51JobFilter.parseSalaryTier("不限"));
    }

    // ==================== 无配置放行 ====================

    @Test
    void emptyConfigPassesEverything() {
        assertTrue(Job51JobFilter.filter(job(), new Job51Config()).isPassed());
        assertTrue(Job51JobFilter.filter(job(), null).isPassed());
        assertTrue(Job51JobFilter.filter(null, new Job51Config()).isPassed());

        // 配置字段均为空列表/空字符串时同样放行
        Job51Config blank = new Job51Config();
        blank.setExperience(list());
        blank.setDegree(list());
        blank.setIndustry(list());
        blank.setScale(list());
        blank.setExpectedSalary("");
        blank.setBlackCompanies(list());
        blank.setBlackRecruiters(list());
        blank.setBlackJobs(list());
        assertTrue(Job51JobFilter.filter(job(), blank).isPassed());
    }

    // ==================== 配置读写与 JSON 元数据解析 ====================

    @Test
    void job51ServiceLoadsAndSavesAlignedFilterFields() {
        Job51ConfigMapper configMapper = mock(Job51ConfigMapper.class);
        Job51Service service = new Job51Service(
                configMapper, mock(Job51OptionMapper.class), mock(Job51Mapper.class), null);

        Job51ConfigEntity entity = new Job51ConfigEntity();
        entity.setId(1L);
        entity.setExperience("[\"1-3年\",\"3-5年\"]");
        entity.setDegree("[\"本科\",\"硕士\"]");
        entity.setIndustry("[\"互联网\"]");
        entity.setScale("[\"1000-5000人\"]");
        entity.setExpectedSalary("10-25");
        entity.setBlackCompanies("[\"某公司\"]");
        entity.setBlackRecruiters("[\"王小明\"]");
        entity.setBlackJobs("[\"销售\"]");
        when(configMapper.selectOne(any())).thenReturn(entity);

        Job51Config loaded = service.loadJob51Config();
        assertEquals(list("1-3年", "3-5年"), loaded.getExperience());
        assertEquals(list("本科", "硕士"), loaded.getDegree());
        assertEquals(list("互联网"), loaded.getIndustry());
        assertEquals(list("1000-5000人"), loaded.getScale());
        assertEquals("10-25", loaded.getExpectedSalary());
        assertEquals(list("某公司"), loaded.getBlackCompanies());
        assertEquals(list("王小明"), loaded.getBlackRecruiters());
        assertEquals(list("销售"), loaded.getBlackJobs());

        // 按 ID 更新时新字段随实体一并交由 Mapper 持久化
        Job51ConfigEntity patch = new Job51ConfigEntity();
        patch.setId(1L);
        patch.setExperience("[\"3-5年\"]");
        patch.setExpectedSalary("15-30");
        when(configMapper.selectById(1L)).thenReturn(patch);
        service.updateConfig(patch);
        verify(configMapper).updateById(patch);
    }

    @Test
    void job51ServiceAutoAddsFilterColumnsForLegacyDatabase(@TempDir Path directory) throws Exception {
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + directory.resolve("job51-filter-test.db"));
        Job51Service service = new Job51Service(null, null, null, source);

        // 模拟旧库：job51_config 缺少新增筛选字段列
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE job51_config (id INTEGER PRIMARY KEY, keywords TEXT, job_area TEXT, salary TEXT)");
            statement.execute("INSERT INTO job51_config (id, keywords) VALUES (1, 'Java')");
        }

        service.ensureJob51OptionTableAndData();
        // 重复执行应幂等
        service.ensureJob51OptionTableAndData();

        try (var connection = source.getConnection();
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT experience, degree, industry, scale, expected_salary, " +
                     "black_companies, black_recruiters, black_jobs FROM job51_config WHERE id = 1")) {
            assertTrue(rows.next());
            assertNull(rows.getString("experience"));
            assertNull(rows.getString("degree"));
            assertNull(rows.getString("industry"));
            assertNull(rows.getString("scale"));
            assertNull(rows.getString("expected_salary"));
            assertNull(rows.getString("black_companies"));
            assertNull(rows.getString("black_recruiters"));
            assertNull(rows.getString("black_jobs"));
        }
    }

    @Test
    void job51ExtractsPageJobSnapshotsFromSearchJson() {
        String json = "{\"data\":{\"items\":[{\"jobId\":100001,\"jobName\":\"Java开发工程师\"," +
                "\"fullCompanyName\":\"示例科技有限公司\",\"provideSalaryString\":\"1-1.5万/月\"," +
                "\"workYearString\":\"1-3年\",\"degreeString\":\"本科\",\"industryType1Str\":\"互联网/电子商务\"," +
                "\"companySizeString\":\"1000-5000人\",\"hrName\":\"王小明\",\"hrPosition\":\"招聘经理\"}]}}";
        Job51 job51 = new Job51(null);

        List<Job51JobFilter.Job51JobSnapshot> snapshots = job51.extractJobSnapshotsFromJson(json);
        assertEquals(1, snapshots.size());
        Job51JobFilter.Job51JobSnapshot snapshot = snapshots.get(0);
        assertEquals(Long.valueOf(100001L), snapshot.getJobId());
        assertEquals("Java开发工程师", snapshot.getJobTitle());
        assertEquals("示例科技有限公司", snapshot.getCompanyName());
        assertEquals("1-1.5万/月", snapshot.getSalaryText());
        assertEquals("1-3年", snapshot.getExperience());
        assertEquals("本科", snapshot.getDegree());
        assertEquals("互联网/电子商务", snapshot.getIndustry());
        assertEquals("1000-5000人", snapshot.getCompanySize());
        assertEquals("王小明", snapshot.getHrName());
        assertEquals("招聘经理", snapshot.getHrTitle());

        // 非法/空 JSON 返回空列表，不抛异常
        assertTrue(job51.extractJobSnapshotsFromJson(null).isEmpty());
        assertTrue(job51.extractJobSnapshotsFromJson("not-a-json").isEmpty());
    }

    @Test
    void cityFilterRejectsJobsOutsideConfiguredCity() {
        Job51Config config = new Job51Config();
        config.setCityNames(list("福州"));

        Job51JobFilter.Job51JobSnapshot shanghai = job();
        shanghai.setJobArea("上海·浦东新区");
        Job51JobFilter.FilterResult rejected = Job51JobFilter.filter(shanghai, config);
        assertFalse(rejected.isPassed());
        assertEquals(Job51JobFilter.CATEGORY_CITY, rejected.getCategory());

        Job51JobFilter.Job51JobSnapshot fuzhou = job();
        fuzhou.setJobArea("福州·鼓楼区");
        assertTrue(Job51JobFilter.filter(fuzhou, config).isPassed());

        // 未配置城市 / 全国 -> 不限制
        Job51Config unrestricted = new Job51Config();
        assertTrue(Job51JobFilter.filter(shanghai, unrestricted).isPassed());
        config.setCityNames(list("全国"));
        assertTrue(Job51JobFilter.filter(shanghai, config).isPassed());
    }
}
