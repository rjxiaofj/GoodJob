// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.zhilian;

import com.goodjob.application.entity.ZhilianJobDataEntity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 智联岗位本地强过滤器单元测试（纯 JUnit，不启动浏览器、不访问数据库）。
 */
class ZhilianJobFilterTest {

    private static ZhilianJobFilter.ZhilianJobSnapshot job(String title, String company, String hrName, String hrTitle,
                                                           String exp, String degree, String industry, String scale,
                                                           String salary, String location) {
        ZhilianJobFilter.ZhilianJobSnapshot s = new ZhilianJobFilter.ZhilianJobSnapshot();
        s.setJobId("J1001");
        s.setJobTitle(title);
        s.setCompanyName(company);
        s.setHrName(hrName);
        s.setHrTitle(hrTitle);
        s.setExperience(exp);
        s.setDegree(degree);
        s.setIndustry(industry);
        s.setCompanyScale(scale);
        s.setSalary(salary);
        s.setLocation(location);
        return s;
    }

    private static ZhilianJobFilter.ZhilianJobSnapshot defaultJob() {
        return job("Java开发工程师", "星辰科技", "王招聘", "招聘经理",
                "1-3年", "本科", "互联网/软件", "100-499人", "15-25K", "福州·鼓楼区");
    }

    // ==================== 基础与放行 ====================

    @Test
    void passesWhenConfigNullOrJobNull() {
        assertTrue(ZhilianJobFilter.filter(defaultJob(), null).isPassed());
        assertTrue(ZhilianJobFilter.filter(null, new ZhilianConfig()).isPassed());
    }

    @Test
    void passesWhenAllFiltersUnlimitedOrBlank() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setExperience("不限");
        cfg.setDegree("不限");
        cfg.setIndustry("不限");
        cfg.setScale("不限");
        cfg.setExpectedSalary("");
        cfg.setCityName("不限");
        assertTrue(ZhilianJobFilter.filter(defaultJob(), cfg).passed());
    }

    @Test
    void supportsZhilianJobDataEntityDirectly() {
        ZhilianJobDataEntity entity = new ZhilianJobDataEntity();
        entity.setJobTitle("Java开发（外包）");
        entity.setCompanyName("某外包公司");
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setBlackJobs("外包");
        ZhilianJobFilter.FilterResult result = ZhilianJobFilter.filter(entity, cfg);
        assertFalse(result.isPassed());
        assertEquals(ZhilianJobFilter.CATEGORY_JOB_BLACKLIST, result.getCategory());
        assertTrue(result.getReason().contains("外包"));
    }

    // ==================== 1. 黑名单 ====================

    @Test
    void companyBlacklistMatchesIgnoringSpacesAndCase() {
        ZhilianJobFilter.ZhilianJobSnapshot s = defaultJob();
        s.setCompanyName("FarBen 法本信息 ABC");
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setBlackCompanies("abc, 其他公司");
        ZhilianJobFilter.FilterResult r = ZhilianJobFilter.filter(s, cfg);
        assertFalse(r.passed);
        assertEquals(ZhilianJobFilter.CATEGORY_COMPANY_BLACKLIST, r.category);
    }

    @Test
    void hrBlacklistMatchesHrNameAndHrTitle() {
        ZhilianConfig byName = new ZhilianConfig();
        byName.setBlackRecruiters("王招");
        assertEquals(ZhilianJobFilter.CATEGORY_RECRUITER_BLACKLIST,
                ZhilianJobFilter.filter(defaultJob(), byName).category);

        ZhilianConfig byTitle = new ZhilianConfig();
        byTitle.setBlackRecruiters("猎头, 招聘经理");
        assertEquals(ZhilianJobFilter.CATEGORY_RECRUITER_BLACKLIST,
                ZhilianJobFilter.filter(defaultJob(), byTitle).category);
    }

    @Test
    void blacklistOrderCompanyBeforeHrBeforeJob() {
        ZhilianJobFilter.ZhilianJobSnapshot s = job("外包开发", "外包公司", "外包HR", "HR",
                "1-3年", "本科", "互联网", "100-499人", "15-20K", "福州");
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setBlackCompanies("外包公司");
        cfg.setBlackRecruiters("外包HR");
        cfg.setBlackJobs("外包");
        assertEquals(ZhilianJobFilter.CATEGORY_COMPANY_BLACKLIST, ZhilianJobFilter.filter(s, cfg).category);

        cfg.setBlackCompanies(" ");
        assertEquals(ZhilianJobFilter.CATEGORY_RECRUITER_BLACKLIST, ZhilianJobFilter.filter(s, cfg).category);

        cfg.setBlackRecruiters("");
        assertEquals(ZhilianJobFilter.CATEGORY_JOB_BLACKLIST, ZhilianJobFilter.filter(s, cfg).category);
    }

    @Test
    void filterCardTextFallbackCatchesBlacklistedCardText() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setBlackCompanies("法本");
        ZhilianJobFilter.FilterResult r = ZhilianJobFilter.filterCardText("Java开发\n法本信息技术有限公司\n15-20K", cfg);
        assertFalse(r.passed());
        assertEquals(ZhilianJobFilter.CATEGORY_COMPANY_BLACKLIST, r.getCategory());
        assertTrue(ZhilianJobFilter.filterCardText("正常公司岗位", cfg).passed());
        assertTrue(ZhilianJobFilter.filterCardText(null, cfg).passed());
    }

    // ==================== 2. 城市 ====================

    @Test
    void cityFilterIgnoresCitySuffixAndPassesUnlimited() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setCityName(" 福州市 ");
        assertTrue(ZhilianJobFilter.filter(defaultJob(), cfg).passed());

        cfg.setCityName("北京");
        ZhilianJobFilter.FilterResult r = ZhilianJobFilter.filter(defaultJob(), cfg);
        assertFalse(r.passed());
        assertEquals(ZhilianJobFilter.CATEGORY_CITY, r.category);

        for (String unlimited : new String[]{"", "0", "不限", "全国", " 全国 "}) {
            cfg.setCityName(unlimited);
            assertTrue(ZhilianJobFilter.filter(defaultJob(), cfg).passed(), "city=" + unlimited);
        }

        // 岗位城市为空时放行
        cfg.setCityName("北京");
        ZhilianJobFilter.ZhilianJobSnapshot emptyLoc = defaultJob();
        emptyLoc.setLocation("");
        emptyLoc.setJobArea(null);
        assertTrue(ZhilianJobFilter.filter(emptyLoc, cfg).passed());
    }

    // ==================== 3. 工作经验 ====================

    @Test
    void experienceUsesHalfOpenIntervalOverlap() {
        ZhilianJobFilter.ZhilianJobSnapshot s = defaultJob();
        s.setExperience("1-3年");
        ZhilianConfig cfg = new ZhilianConfig();

        cfg.setExperience("1-3年,5-10年");
        assertTrue(ZhilianJobFilter.filter(s, cfg).passed());

        // [3,5) 与 [1,3) 端点接触但半开无交集 -> 拦截
        cfg.setExperience("3-5年");
        ZhilianJobFilter.FilterResult r = ZhilianJobFilter.filter(s, cfg);
        assertFalse(r.passed());
        assertEquals(ZhilianJobFilter.CATEGORY_EXPERIENCE, r.category);

        // 5年以上 与 [3,5) 无交集 -> 拦截
        s.setExperience("5年以上");
        assertFalse(ZhilianJobFilter.filter(s, cfg).passed());

        // 5年以上 与 3-6年 有交集 -> 放行
        cfg.setExperience("3-6年");
        assertTrue(ZhilianJobFilter.filter(s, cfg).passed());
    }

    @Test
    void experienceUnrestrictedOrBlankJobPasses() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setExperience("3-5年");
        for (String exp : new String[]{null, "", "经验不限", "无需经验", "不要求经验"}) {
            ZhilianJobFilter.ZhilianJobSnapshot s = defaultJob();
            s.setExperience(exp);
            assertTrue(ZhilianJobFilter.filter(s, cfg).passed(), "exp=" + exp);
        }

        // 应届生点区间与 1年以内 重叠，与 3-5年 不重叠
        ZhilianJobFilter.ZhilianJobSnapshot fresh = defaultJob();
        fresh.setExperience("应届生");
        cfg.setExperience("在校/应届");
        assertTrue(ZhilianJobFilter.filter(fresh, cfg).passed());
        cfg.setExperience("3-5年");
        assertFalse(ZhilianJobFilter.filter(fresh, cfg).passed());
    }

    // ==================== 4. 学历 ====================

    @Test
    void degreeLevelComparisonAndAtLeastSemantics() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setDegree("本科,硕士");

        assertTrue(ZhilianJobFilter.filter(jobWithDegree("本科"), cfg).passed());
        assertTrue(ZhilianJobFilter.filter(jobWithDegree("统招本科"), cfg).passed());
        assertFalse(ZhilianJobFilter.filter(jobWithDegree("大专"), cfg).passed());

        // 岗位 本科及以上：用户最高勾选硕士 >= 本科 -> 放行
        assertTrue(ZhilianJobFilter.filter(jobWithDegree("本科及以上"), cfg).passed());

        // 岗位 硕士及以上：用户最高为本科 -> 拦截；加上硕士 -> 放行
        cfg.setDegree("本科");
        assertFalse(ZhilianJobFilter.filter(jobWithDegree("硕士及以上"), cfg).passed());
        cfg.setDegree("本科,硕士");
        assertTrue(ZhilianJobFilter.filter(jobWithDegree("硕士及以上"), cfg).passed());

        // 岗位为空/学历不限 -> 放行
        cfg.setDegree("博士");
        assertTrue(ZhilianJobFilter.filter(jobWithDegree(null), cfg).passed());
        assertTrue(ZhilianJobFilter.filter(jobWithDegree("学历不限"), cfg).passed());
    }

    private static ZhilianJobFilter.ZhilianJobSnapshot jobWithDegree(String degree) {
        ZhilianJobFilter.ZhilianJobSnapshot s = defaultJob();
        s.setDegree(degree);
        return s;
    }

    // ==================== 5. 行业 ====================

    @Test
    void industryBidirectionalContainsAndUnrestrictedPass() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setIndustry("互联网");
        assertTrue(ZhilianJobFilter.filter(defaultJob(), cfg).passed());

        ZhilianJobFilter.ZhilianJobSnapshot plainIndustry = defaultJob();
        plainIndustry.setIndustry("互联网");
        cfg.setIndustry("互联网/软件");
        assertTrue(ZhilianJobFilter.filter(plainIndustry, cfg).passed());

        cfg.setIndustry("金融,教育");
        ZhilianJobFilter.FilterResult r = ZhilianJobFilter.filter(defaultJob(), cfg);
        assertFalse(r.passed());
        assertEquals(ZhilianJobFilter.CATEGORY_INDUSTRY, r.category);

        ZhilianJobFilter.ZhilianJobSnapshot blank = defaultJob();
        blank.setIndustry(null);
        assertTrue(ZhilianJobFilter.filter(blank, cfg).passed());
    }

    // ==================== 6. 公司规模 ====================

    @Test
    void scaleUsesRangeOverlapWithTextFallback() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setScale("100-499人");
        assertTrue(ZhilianJobFilter.filter(defaultJob(), cfg).passed());

        cfg.setScale("20-50人");
        assertFalse(ZhilianJobFilter.filter(defaultJob(), cfg).passed());

        // 区间有交集：80-200人 与 100-499人
        cfg.setScale("100-499人");
        ZhilianJobFilter.ZhilianJobSnapshot s = defaultJob();
        s.setCompanyScale("80-200人");
        assertTrue(ZhilianJobFilter.filter(s, cfg).passed());

        // 岗位规模为空/不限 -> 放行
        cfg.setScale("10000人以上");
        s.setCompanyScale("规模不限");
        assertTrue(ZhilianJobFilter.filter(s, cfg).passed());
        s.setCompanyScale("");
        assertTrue(ZhilianJobFilter.filter(s, cfg).passed());
    }

    // ==================== 7. 期望薪资 ====================

    @Test
    void expectedSalaryOverlapAndFormats() {
        ZhilianConfig cfg = new ZhilianConfig();
        cfg.setExpectedSalary("20-30");

        assertTrue(ZhilianJobFilter.filter(jobWithSalary("20-40K"), cfg).passed());
        assertTrue(ZhilianJobFilter.filter(jobWithSalary("15-25K"), cfg).passed());
        assertFalse(ZhilianJobFilter.filter(jobWithSalary("10-19K"), cfg).passed());

        // 万/月
        assertTrue(ZhilianJobFilter.filter(jobWithSalary("2.5万-3.5万/月"), cfg).passed());
        // 千与万混合
        assertTrue(ZhilianJobFilter.filter(jobWithSalary("18千-2.5万"), cfg).passed());
        // 日薪 1000元/天 折算约 21.75K/月，与 20-30 有交集
        assertTrue(ZhilianJobFilter.filter(jobWithSalary("1000元/天"), cfg).passed());
        // 200元/天 折算约 4.35K/月 -> 拦截
        assertFalse(ZhilianJobFilter.filter(jobWithSalary("200元/天"), cfg).passed());
        // 年薪 30-40万/年 折算月薪约 25K~33.33K -> 与 20-30 有交集
        assertTrue(ZhilianJobFilter.filter(jobWithSalary("30-40万/年"), cfg).passed());

        // 配置了期望薪资时，面议或无法解析一律拦截
        assertEquals(ZhilianJobFilter.CATEGORY_SALARY,
                ZhilianJobFilter.filter(jobWithSalary("薪资面议"), cfg).category);
        assertFalse(ZhilianJobFilter.filter(jobWithSalary("薪资面议"), cfg).passed());
        assertFalse(ZhilianJobFilter.filter(jobWithSalary("详谈"), cfg).passed());

        // 期望薪资未配置时不限制，面议岗位也放行
        cfg.setExpectedSalary("");
        assertTrue(ZhilianJobFilter.filter(jobWithSalary("面议"), cfg).passed());
    }

    private static ZhilianJobFilter.ZhilianJobSnapshot jobWithSalary(String salary) {
        ZhilianJobFilter.ZhilianJobSnapshot s = defaultJob();
        s.setSalary(salary);
        return s;
    }
}
