// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.liepin;

import com.goodjob.application.entity.LiepinEntity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 猎聘岗位本地过滤器单元测试（纯 JUnit，不启动浏览器、不访问网络）。
 */
class LiepinJobFilterTest {

    private static LiepinEntity job(String title, String company, String hrName, String hrTitle,
                                    String exp, String edu, String industry, String scale, String salary) {
        LiepinEntity e = new LiepinEntity();
        e.setJobId(1L);
        e.setJobTitle(title);
        e.setCompName(company);
        e.setHrName(hrName);
        e.setHrTitle(hrTitle);
        e.setJobExpReq(exp);
        e.setJobEduReq(edu);
        e.setCompIndustry(industry);
        e.setCompScale(scale);
        e.setJobSalaryText(salary);
        return e;
    }

    private static LiepinConfig config() {
        return new LiepinConfig();
    }

    // ==================== 无配置放行 ====================

    @Test
    void passesWhenConfigNullOrEmpty() {
        LiepinEntity entity = job("Java开发", "某公司", "张三", "HR", "1-3年", "本科",
                "互联网", "100-499人", "15-25k");
        assertTrue(LiepinJobFilter.filter(entity, null).isPassed());
        assertTrue(LiepinJobFilter.filter(entity, config()).isPassed());
        // 配置为「不限」时同样放行
        LiepinConfig cfg = config();
        cfg.setExperience("不限");
        cfg.setDegree("不限");
        cfg.setIndustry("不限");
        cfg.setScale("不限");
        cfg.setExpectedSalary("");
        assertTrue(LiepinJobFilter.filter(entity, cfg).isPassed());
    }

    @Test
    void passesWhenEntityNull() {
        assertTrue(LiepinJobFilter.filter(null, config()).isPassed());
    }

    // ==================== 黑名单 ====================

    @Test
    void rejectsCompanyBlacklistIgnoringSpacesAndCase() {
        LiepinEntity entity = job("Java开发", "法本信息技术 ABC", "张三", "HR",
                "1-3年", "本科", "互联网", "100-499人", "15-25k");
        LiepinConfig cfg = config();
        cfg.setBlackCompanies(" 法本信息 , 其他公司");
        LiepinJobFilter.FilterResult result = LiepinJobFilter.filter(entity, cfg);
        assertFalse(result.isPassed());
        assertTrue(result.getReason().contains("公司黑名单"));

        // 忽略空格与大小写
        LiepinConfig cfg2 = config();
        cfg2.setBlackCompanies("abc");
        assertFalse(LiepinJobFilter.filter(entity, cfg2).isPassed());
    }

    @Test
    void rejectsRecruiterBlacklistByHrNameOrHrTitle() {
        LiepinEntity entity = job("Java开发", "好公司", "猎头小王", "招聘顾问",
                "1-3年", "本科", "互联网", "100-499人", "15-25k");
        LiepinConfig cfgByName = config();
        cfgByName.setBlackRecruiters("小王");
        LiepinJobFilter.FilterResult r1 = LiepinJobFilter.filter(entity, cfgByName);
        assertFalse(r1.isPassed());
        assertTrue(r1.getReason().contains("HR黑名单"));

        LiepinConfig cfgByTitle = config();
        cfgByTitle.setBlackRecruiters("招聘顾问");
        assertFalse(LiepinJobFilter.filter(entity, cfgByTitle).isPassed());
    }

    @Test
    void rejectsJobBlacklistByTitle() {
        LiepinEntity entity = job("Java开发（外包）", "好公司", "张三", "HR",
                "1-3年", "本科", "互联网", "100-499人", "15-25k");
        LiepinConfig cfg = config();
        cfg.setBlackJobs("外包,驻场");
        LiepinJobFilter.FilterResult result = LiepinJobFilter.filter(entity, cfg);
        assertFalse(result.isPassed());
        assertTrue(result.getReason().contains("岗位黑名单"));
    }

    // ==================== 经验过滤 ====================

    @Test
    void experienceFilterMatchesCommonTexts() {
        LiepinEntity entity = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "本科", "互联网", "100-499人", "15-25k");
        LiepinConfig cfg = config();
        cfg.setExperience("1-3年");
        assertTrue(LiepinJobFilter.filter(entity, cfg).isPassed());

        cfg.setExperience("3-5年");
        LiepinJobFilter.FilterResult rejected = LiepinJobFilter.filter(entity, cfg);
        assertFalse(rejected.isPassed());
        assertTrue(rejected.getReason().contains("工作经验"));

        // 在校/应届 配置可匹配 应届生
        LiepinEntity fresh = job("Java开发", "好公司", "张三", "HR",
                "应届生", "本科", "互联网", "100-499人", "15-25k");
        cfg.setExperience("在校/应届");
        assertTrue(LiepinJobFilter.filter(fresh, cfg).isPassed());

        // 1年以内 配置匹配 1年以内
        LiepinEntity oneYear = job("Java开发", "好公司", "张三", "HR",
                "1年以内", "本科", "互联网", "100-499人", "15-25k");
        cfg.setExperience("1年以内");
        assertTrue(LiepinJobFilter.filter(oneYear, cfg).isPassed());
    }

    // ==================== 学历过滤 ====================

    @Test
    void degreeFilterMatchesCommonTexts() {
        LiepinConfig cfg = config();
        cfg.setDegree("本科");

        LiepinEntity unified = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "统招本科", "互联网", "100-499人", "15-25k");
        assertTrue(LiepinJobFilter.filter(unified, cfg).isPassed());

        LiepinEntity bachelorPlus = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "本科及以上", "互联网", "100-499人", "15-25k");
        assertTrue(LiepinJobFilter.filter(bachelorPlus, cfg).isPassed());

        LiepinEntity college = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "大专", "互联网", "100-499人", "15-25k");
        LiepinJobFilter.FilterResult rejected = LiepinJobFilter.filter(college, cfg);
        assertFalse(rejected.isPassed());
        assertTrue(rejected.getReason().contains("学历"));

        // 学历不限配置不限制
        cfg.setDegree("学历不限");
        assertTrue(LiepinJobFilter.filter(college, cfg).isPassed());
    }

    // ==================== 行业与公司规模 ====================

    @Test
    void industryFilterMatchesContains() {
        LiepinConfig cfg = config();
        cfg.setIndustry("互联网");
        LiepinEntity entity = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "本科", "互联网/电子商务", "100-499人", "15-25k");
        assertTrue(LiepinJobFilter.filter(entity, cfg).isPassed());

        cfg.setIndustry("金融");
        LiepinJobFilter.FilterResult rejected = LiepinJobFilter.filter(entity, cfg);
        assertFalse(rejected.isPassed());
        assertTrue(rejected.getReason().contains("行业"));
    }

    @Test
    void scaleFilterMatchesRange() {
        LiepinConfig cfg = config();
        cfg.setScale("100-499人");
        LiepinEntity entity = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "本科", "互联网", "100-499人", "15-25k");
        assertTrue(LiepinJobFilter.filter(entity, cfg).isPassed());

        LiepinEntity big = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "本科", "互联网", "10000人以上", "15-25k");
        LiepinJobFilter.FilterResult rejected = LiepinJobFilter.filter(big, cfg);
        assertFalse(rejected.isPassed());
        assertTrue(rejected.getReason().contains("规模"));
    }

    // ==================== 期望薪资 ====================

    @Test
    void salaryFilterChecksRangeIntersection() {
        LiepinConfig cfg = config();
        cfg.setExpectedSalary("10-25");

        LiepinEntity overlap = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "本科", "互联网", "100-499人", "15-25k·14薪");
        assertTrue(LiepinJobFilter.filter(overlap, cfg).isPassed());

        LiepinEntity noOverlap = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "本科", "互联网", "100-499人", "30-40k");
        LiepinJobFilter.FilterResult r1 = LiepinJobFilter.filter(noOverlap, cfg);
        assertFalse(r1.isPassed());
        assertTrue(r1.getReason().contains("薪资"));

        // 日薪岗位按 21.75 天折算月薪后比较
        LiepinEntity perDay = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "本科", "互联网", "100-499人", "200-300元/天");
        cfg.setExpectedSalary("4-6");
        assertTrue(LiepinJobFilter.filter(perDay, cfg).isPassed());
    }

    @Test
    void salaryFilterRejectsNegotiableWhenExpectedConfigured() {
        LiepinConfig cfg = config();
        cfg.setExpectedSalary("10-25");
        LiepinEntity negotiable = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "本科", "互联网", "100-499人", "面议");
        LiepinJobFilter.FilterResult result = LiepinJobFilter.filter(negotiable, cfg);
        assertFalse(result.isPassed());
        assertTrue(result.getReason().contains("薪资"));
    }

    @Test
    void combinedFiltersPassAndReject() {
        LiepinConfig cfg = config();
        cfg.setBlackCompanies("黑名单公司");
        cfg.setBlackRecruiters("猎头");
        cfg.setBlackJobs("外包");
        cfg.setExperience("1-3年");
        cfg.setDegree("本科");
        cfg.setIndustry("互联网");
        cfg.setScale("100-499人");
        cfg.setExpectedSalary("10-25");

        LiepinEntity good = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "本科", "互联网", "100-499人", "15-25k");
        assertTrue(LiepinJobFilter.filter(good, cfg).isPassed());

        LiepinEntity bad = job("Java开发（外包）", "好公司", "张三", "HR",
                "1-3年", "本科", "互联网", "100-499人", "15-25k");
        assertFalse(LiepinJobFilter.filter(bad, cfg).isPassed());
    }

    // ==================== 经验/学历「不限」与空值放行（修复误杀） ====================

    @Test
    void experienceUnlimitedOrEmptyAlwaysPasses() {
        LiepinConfig cfg = config();
        cfg.setExperience("1-3年");

        // 岗位经验为空、经验不限、无需经验、不要求：无论用户选什么经验都应放行
        for (String exp : new String[]{null, "", "   ", "不限", "经验不限", "无需经验", "不要求"}) {
            LiepinEntity entity = job("Java开发", "好公司", "张三", "HR",
                    exp, "本科", "互联网", "100-499人", "15-25k");
            assertTrue(LiepinJobFilter.filter(entity, cfg).isPassed(),
                    "岗位经验为「" + exp + "」时应放行");
        }

        // 用户配置为「经验不限」或空时，对任何经验岗位都不限制
        LiepinConfig unlimitedCfg = config();
        unlimitedCfg.setExperience("经验不限");
        LiepinEntity senior = job("Java开发", "好公司", "张三", "HR",
                "10年以上", "本科", "互联网", "100-499人", "15-25k");
        assertTrue(LiepinJobFilter.filter(senior, unlimitedCfg).isPassed());

        LiepinConfig emptyCfg = config();
        emptyCfg.setExperience("");
        assertTrue(LiepinJobFilter.filter(senior, emptyCfg).isPassed());
    }

    @Test
    void experienceIntervalMatrixMatchesHalfOpenSemantics() {
        // 用户选择 1-3年,3-5年，覆盖 [1,5)
        LiepinConfig cfg = config();
        cfg.setExperience("1-3年,3-5年");

        // 以下岗位与用户区间有交集，应放行
        for (String exp : new String[]{"2年以上", "2-10年", "3-6年", "1-3年", "3-5年"}) {
            LiepinEntity entity = job("Java开发", "好公司", "张三", "HR",
                    exp, "本科", "互联网", "100-499人", "15-25k");
            assertTrue(LiepinJobFilter.filter(entity, cfg).isPassed(),
                    "岗位经验「" + exp + "」应与用户 [1-3年,3-5年] 有交集而放行");
        }

        // 以下岗位下限 >= 5，与 [1,5) 无交集，应拦截
        for (String exp : new String[]{"5年以上", "5-10年", "8年以上", "10年以上"}) {
            LiepinEntity entity = job("Java开发", "好公司", "张三", "HR",
                    exp, "本科", "互联网", "100-499人", "15-25k");
            LiepinJobFilter.FilterResult result = LiepinJobFilter.filter(entity, cfg);
            assertFalse(result.isPassed(), "岗位经验「" + exp + "」应被拦截");
            assertTrue(result.getReason().contains("工作经验"));
        }
    }

    @Test
    void experienceUnlimitedJobPassesForAnySelectedExperience() {
        // 用户只选 3-5年，岗位写「经验不限」必须放行
        LiepinConfig cfg = config();
        cfg.setExperience("3-5年");
        LiepinEntity entity = job("Java开发", "好公司", "张三", "HR",
                "经验不限", "本科", "互联网", "100-499人", "15-25k");
        assertTrue(LiepinJobFilter.filter(entity, cfg).isPassed());
    }

    @Test
    void degreeUnlimitedOrEmptyAlwaysPasses() {
        LiepinConfig cfg = config();
        cfg.setDegree("本科");

        for (String edu : new String[]{null, "", "   ", "不限", "学历不限", "不要求"}) {
            LiepinEntity entity = job("Java开发", "好公司", "张三", "HR",
                    "1-3年", edu, "互联网", "100-499人", "15-25k");
            assertTrue(LiepinJobFilter.filter(entity, cfg).isPassed(),
                    "岗位学历为「" + edu + "」时应放行");
        }
    }

    @Test
    void degreeAtLeastSemanticsMatchesUserDegree() {
        LiepinConfig cfg = config();
        cfg.setDegree("本科");

        // 岗位「大专及以上」：本科用户满足下限，应放行
        LiepinEntity collegePlus = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "大专及以上", "互联网", "100-499人", "15-25k");
        assertTrue(LiepinJobFilter.filter(collegePlus, cfg).isPassed());

        // 岗位「硕士及以上」：本科用户不满足下限，应拦截
        LiepinEntity masterPlus = job("Java开发", "好公司", "张三", "HR",
                "1-3年", "硕士及以上", "互联网", "100-499人", "15-25k");
        assertFalse(LiepinJobFilter.filter(masterPlus, cfg).isPassed());
    }

    // ==================== 行业/规模为空或「不限」放行 ====================

    @Test
    void industryAndScaleEmptyOrUnlimitedPass() {
        LiepinConfig cfg = config();
        cfg.setIndustry("互联网");
        cfg.setScale("100-499人");

        for (String industry : new String[]{null, "", "不限"}) {
            for (String scale : new String[]{null, "", "不限"}) {
                LiepinEntity entity = job("Java开发", "好公司", "张三", "HR",
                        "1-3年", "本科", industry, scale, "15-25k");
                assertTrue(LiepinJobFilter.filter(entity, cfg).isPassed(),
                        "行业「" + industry + "」规模「" + scale + "」为空或不限时应放行");
            }
        }
    }

    @Test
    void cityFilterRejectsJobsOutsideConfiguredCity() {
        LiepinConfig cfg = config();
        cfg.setCityName("福州");

        LiepinEntity shanghai = job("AI应用", "好公司", "张三", "HR",
                "1-3年", "本科", "互联网", "100-499人", "15-25k");
        shanghai.setJobArea("上海-黄浦区");
        LiepinJobFilter.FilterResult rejected = LiepinJobFilter.filter(shanghai, cfg);
        assertFalse(rejected.isPassed());
        assertTrue(rejected.getReason().contains("城市不符"));

        LiepinEntity fuzhou = job("AI应用", "好公司", "张三", "HR",
                "1-3年", "本科", "互联网", "100-499人", "15-25k");
        fuzhou.setJobArea("福州-鼓楼区");
        assertTrue(LiepinJobFilter.filter(fuzhou, cfg).isPassed());

        // 全国/不限不限制
        cfg.setCityName("全国");
        assertTrue(LiepinJobFilter.filter(shanghai, cfg).isPassed());
    }

    @Test
    void cardTextBlacklistFallbackCatchesBlacklistedCompany() {
        LiepinConfig cfg = config();
        cfg.setBlackCompanies("紫讯,新大陆");
        LiepinJobFilter.FilterResult result = LiepinJobFilter.filterCardText(
                "紫讯科技 招聘 AI研发培训生 10-15k 福州", cfg);
        assertFalse(result.isPassed());
        assertTrue(result.getReason().contains("公司黑名单"));
        assertTrue(LiepinJobFilter.filterCardText("正常公司 招聘 Java开发", cfg).isPassed());
    }
}
