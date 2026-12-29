// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.boss;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class BossJobFilterTest {

    private static List<String> list(String... values) {
        return Arrays.asList(values);
    }

    // ==================== 公司黑名单 ====================

    @Test
    void companyBlacklistMatchesBrandName() {
        assertTrue(BossJobFilter.matchesBlacklist(Set.of("紫讯"), "紫讯科技有限公司"));
    }

    @Test
    void companyBlacklistMatchesComNameAlias() {
        JSONObject zpData = new JSONObject()
                .put("brandComInfo", new JSONObject()
                        .put("brandName", "英合云")
                        .put("comName", "福州英合云网络科技有限公司"));
        List<String> names = BossJobFilter.extractCompanyNames(zpData);
        assertTrue(names.contains("英合云"));
        assertTrue(names.contains("福州英合云网络科技有限公司"));

        // 黑名单写的是工商全称，brandName 没命中也要被 comName 命中
        BossJobFilter.FilterResult result = BossJobFilter.filter(
                "Java开发", "15-25K", "1-3年",
                names, "张三", "HR", "刚刚活跃",
                Set.of("福州英合云"), Set.of(), Set.of(),
                list("0"), list("0"), false);
        assertTrue(result.filtered());
        assertEquals(BossJobFilter.CATEGORY_COMPANY_BLACKLIST, result.category());
    }

    @Test
    void blacklistMatchingIsCaseAndWhitespaceInsensitive() {
        assertTrue(BossJobFilter.matchesBlacklist(Set.of("  acme  "), "ACME Technology"));
        assertTrue(BossJobFilter.matchesBlacklist(Set.of("AcMe"), "上海acme网络"));
        assertTrue(BossJobFilter.matchesBlacklist(Set.of("  紫讯 "), "福州紫讯科技"));
        assertFalse(BossJobFilter.matchesBlacklist(Set.of("  "), "任何公司"));
    }

    // ==================== 岗位 / HR 黑名单 ====================

    @Test
    void jobBlacklistMatchesIgnoringCaseAndSpaces() {
        BossJobFilter.FilterResult r = BossJobFilter.filter(
                "高级 Java 工程师", "20-30K", "3-5年",
                list("某公司"), "张三", "技术总监", "刚刚活跃",
                Set.of(), Set.of(), Set.of(" java "),
                list("0"), list("0"), false);
        assertTrue(r.filtered());
        assertEquals(BossJobFilter.CATEGORY_JOB_BLACKLIST, r.category());
    }

    @Test
    void recruiterBlacklistMatchesTitleAndName() {
        // 命中 HR 职位 title
        BossJobFilter.FilterResult byTitle = BossJobFilter.filter(
                "Java开发", "20-30K", "3-5年",
                list("某公司"), "张三", "外包招聘经理", "刚刚活跃",
                Set.of(), Set.of("招聘经理"), Set.of(),
                list("0"), list("0"), false);
        assertTrue(byTitle.filtered());
        assertEquals(BossJobFilter.CATEGORY_RECRUITER_BLACKLIST, byTitle.category());

        // 命中 HR 姓名 name
        BossJobFilter.FilterResult byName = BossJobFilter.filter(
                "Java开发", "20-30K", "3-5年",
                list("某公司"), " 王小明 ", "技术总监", "刚刚活跃",
                Set.of(), Set.of("王小明"), Set.of(),
                list("0"), list("0"), false);
        assertTrue(byName.filtered());
        assertEquals(BossJobFilter.CATEGORY_RECRUITER_BLACKLIST, byName.category());
    }

    // ==================== 薪资过滤 ====================

    @Test
    void salaryRangesAcceptOverlappingBands() {
        List<String> configured = list("404", "405", "406"); // 5-10K, 10-20K, 20-50K
        assertTrue(BossJobFilter.isSalaryAccepted("15-25K·14薪", configured));
        assertFalse(BossJobFilter.isSalaryAccepted("3-4K", configured));
        assertFalse(BossJobFilter.isSalaryAccepted("60-80K", configured));
        assertFalse(BossJobFilter.isSalaryAccepted("200元/天", configured));
        assertFalse(BossJobFilter.isSalaryAccepted("面议", configured));
        assertFalse(BossJobFilter.isSalaryAccepted("", configured));
    }

    @Test
    void salaryRangesSupportNamesAndUnits() {
        List<String> byName = list("5-10K", "10-20K", "20-50K");
        assertTrue(BossJobFilter.isSalaryAccepted("15-25K", byName));
        assertFalse(BossJobFilter.isSalaryAccepted("3-4K", byName));

        assertTrue(BossJobFilter.isSalaryAccepted("20K", list("405")));
        assertFalse(BossJobFilter.isSalaryAccepted("20K", list("404")));
        assertTrue(BossJobFilter.isSalaryAccepted("3000-5000元/月", list("403")));
        assertFalse(BossJobFilter.isSalaryAccepted("3000-4000元/月", list("404")));

        // 日薪按 21.75 天折算：200元/天 ≈ 4.35K，命中 3-5K，不命中 5-10K
        assertTrue(BossJobFilter.isSalaryAccepted("200元/天", list("403")));
        assertFalse(BossJobFilter.isSalaryAccepted("200元/天", list("404")));
        assertTrue(BossJobFilter.isSalaryAccepted("150-200元/天", list("403")));
    }

    @Test
    void salaryUnlimitedAcceptsEverything() {
        assertTrue(BossJobFilter.isSalaryAccepted("面议", list("0")));
        assertTrue(BossJobFilter.isSalaryAccepted("3-4K", List.of()));
        assertTrue(BossJobFilter.isSalaryAccepted("3-4K", null));
        assertTrue(BossJobFilter.isSalaryAccepted("60-80K", list("不限")));
        // 混有 0 与具体选项时忽略 0，以具体选项为准
        assertFalse(BossJobFilter.isSalaryAccepted("3-4K", list("0", "404")));
        assertTrue(BossJobFilter.isSalaryAccepted("6-8K", list("0", "404")));
    }

    @Test
    void salaryParsesEncryptedFontAndBonusSuffix() {
        // \uE8F1\uE8F5 = 15, \uE8F2\uE8F5 = 25
        String encoded = "\uE8F1\uE8F5-\uE8F2\uE8F5K·14薪";
        assertEquals("15-25K·14薪", BossJobFilter.decodeSalaryText(encoded));
        BossJobFilter.SalaryRange range = BossJobFilter.parseSalaryRange(encoded);
        assertNotNull(range);
        assertEquals(15.0, range.minK(), 0.001);
        assertEquals(25.0, range.maxK(), 0.001);
        assertTrue(BossJobFilter.isSalaryAccepted(encoded, list("405")));
    }

    // ==================== 经验过滤 ====================

    @Test
    void experienceFilterMatchesConfiguredBands() {
        List<String> configured = list("104", "105", "106"); // 1-3年, 3-5年, 5-10年
        assertTrue(BossJobFilter.isExperienceAccepted("1-3年", configured));
        assertTrue(BossJobFilter.isExperienceAccepted("3-5年", configured));
        assertTrue(BossJobFilter.isExperienceAccepted("5-10年", configured));
        assertFalse(BossJobFilter.isExperienceAccepted("10年以上", configured));
        assertFalse(BossJobFilter.isExperienceAccepted("在校/应届", configured));
        assertFalse(BossJobFilter.isExperienceAccepted("1年以内", configured));
        assertFalse(BossJobFilter.isExperienceAccepted("经验不限", configured));
        assertFalse(BossJobFilter.isExperienceAccepted("", configured));
    }

    @Test
    void experienceSynonymsAndCodes() {
        // 在校/应届 同时匹配 在校生(108) 和 应届毕业生(102)
        assertTrue(BossJobFilter.isExperienceAccepted("在校/应届", list("108")));
        assertTrue(BossJobFilter.isExperienceAccepted("在校/应届", list("102")));
        assertTrue(BossJobFilter.isExperienceAccepted("应届生", list("102")));
        assertFalse(BossJobFilter.isExperienceAccepted("应届生", list("108")));
        // 1年以内 匹配 1年以下(103)
        assertTrue(BossJobFilter.isExperienceAccepted("1年以内", list("103")));
        assertTrue(BossJobFilter.isExperienceAccepted("1年以下", list("103")));
        // 经验不限 / 不限 匹配 101
        assertTrue(BossJobFilter.isExperienceAccepted("经验不限", list("101")));
        assertTrue(BossJobFilter.isExperienceAccepted("不限", list("101")));
        assertFalse(BossJobFilter.isExperienceAccepted("经验不限", list("104")));
        // 名称形式配置
        assertTrue(BossJobFilter.isExperienceAccepted("3-5年", list("1-3年", "3-5年")));
        // 不限配置
        assertTrue(BossJobFilter.isExperienceAccepted("10年以上", list("0")));
        assertTrue(BossJobFilter.isExperienceAccepted("在校/应届", list("不限")));
        assertTrue(BossJobFilter.isExperienceAccepted("10年以上", List.of()));
        // 混有 0 与具体选项时忽略 0
        assertFalse(BossJobFilter.isExperienceAccepted("10年以上", list("0", "104")));
        assertTrue(BossJobFilter.isExperienceAccepted("1-3年", list("0", "104")));
    }

    // ==================== 统一过滤结果 ====================

    @Test
    void unifiedFilterRejectsSalaryAndExperienceWithReason() {
        BossJobFilter.FilterResult salaryRejected = BossJobFilter.filter(
                "Java开发", "3-4K", "1-3年",
                list("某公司"), "张三", "HR", "刚刚活跃",
                Set.of(), Set.of(), Set.of(),
                list("404", "405"), list("104"), false);
        assertTrue(salaryRejected.filtered());
        assertEquals(BossJobFilter.CATEGORY_SALARY, salaryRejected.category());
        assertTrue(salaryRejected.reason().contains("3-4K"));

        BossJobFilter.FilterResult expRejected = BossJobFilter.filter(
                "Java开发", "15-25K", "10年以上",
                list("某公司"), "张三", "HR", "刚刚活跃",
                Set.of(), Set.of(), Set.of(),
                list("405"), list("104"), false);
        assertTrue(expRejected.filtered());
        assertEquals(BossJobFilter.CATEGORY_EXPERIENCE, expRejected.category());

        BossJobFilter.FilterResult passed = BossJobFilter.filter(
                "Java开发", "15-25K·14薪", "1-3年",
                list("某公司"), "张三", "HR", "刚刚活跃",
                Set.of(), Set.of(), Set.of(),
                list("405"), list("104"), false);
        assertFalse(passed.filtered());
    }

    @Test
    void deadHrFilterStillWorks() {
        BossJobFilter.FilterResult rejected = BossJobFilter.filter(
                "Java开发", "15-25K", "1-3年",
                list("某公司"), "张三", "HR", "半年前活跃",
                Set.of(), Set.of(), Set.of(),
                list("405"), list("104"), true);
        assertTrue(rejected.filtered());
        assertEquals(BossJobFilter.CATEGORY_HR_INACTIVE, rejected.category());
    }

    @Test
    void cityFilterRejectsJobsOutsideConfiguredCity() {
        // 岗位在上海，配置城市福州 -> 拦截
        BossJobFilter.FilterResult rejected = BossJobFilter.filter(
                "AI智能体销售", "10-15K", "1-3年",
                list("某公司"), "张三", "HR", "刚刚活跃",
                Set.of(), Set.of(), Set.of(),
                list("0"), list("0"), false,
                Set.of("福州"), "上海");
        assertTrue(rejected.filtered());
        assertEquals(BossJobFilter.CATEGORY_CITY, rejected.category());

        // 岗位在福州 -> 放行
        BossJobFilter.FilterResult accepted = BossJobFilter.filter(
                "AI智能体销售", "10-15K", "1-3年",
                list("某公司"), "张三", "HR", "刚刚活跃",
                Set.of(), Set.of(), Set.of(),
                list("0"), list("0"), false,
                Set.of("福州"), "福州");
        assertFalse(accepted.filtered());

        // 配置全国 -> 不限制
        assertTrue(BossJobFilter.isCityAccepted("上海", Set.of("全国")));
        // 岗位地点缺失 -> 放行，避免误杀
        assertTrue(BossJobFilter.isCityAccepted(null, Set.of("福州")));
    }
}
