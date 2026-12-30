// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.zhilian;

import com.goodjob.application.entity.ZhilianJobDataEntity;
import com.goodjob.application.service.ZhilianService;
import lombok.Data;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 智联招聘岗位本地强过滤器。
 * 过滤顺序：黑名单（公司/HR/岗位） -> 城市 -> 工作经验 -> 学历 -> 行业 -> 公司规模 -> 期望薪资。
 */
public final class ZhilianJobFilter {

    public static final String CATEGORY_COMPANY_BLACKLIST = "公司黑名单";
    public static final String CATEGORY_RECRUITER_BLACKLIST = "HR黑名单";
    public static final String CATEGORY_JOB_BLACKLIST = "岗位黑名单";
    public static final String CATEGORY_CITY = "城市不符";
    public static final String CATEGORY_EXPERIENCE = "经验不符";
    public static final String CATEGORY_DEGREE = "学历不符";
    public static final String CATEGORY_INDUSTRY = "行业不符";
    public static final String CATEGORY_SCALE = "公司规模不符";
    public static final String CATEGORY_SALARY = "薪资不符";

    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\d+(?:\\.\\d+)?");

    private ZhilianJobFilter() {
    }

    /** 过滤快照（同时支持直接由 ZhilianJobDataEntity 转换） */
    @Data
    public static class ZhilianJobSnapshot {
        private String jobId;
        private String jobTitle;
        private String companyName;
        private String salary;
        private String salaryText;
        private String location;
        private String jobArea;
        private String experience;
        private String degree;
        private String industry;
        private String companyScale;
        private String companySize;
        private String hrName;
        private String hrTitle;

        public static ZhilianJobSnapshot fromEntity(ZhilianJobDataEntity entity) {
            if (entity == null) return null;
            ZhilianJobSnapshot s = new ZhilianJobSnapshot();
            s.setJobId(entity.getJobId());
            s.setJobTitle(entity.getJobTitle());
            s.setCompanyName(entity.getCompanyName());
            s.setSalary(entity.getSalary());
            s.setSalaryText(entity.getSalary());
            s.setLocation(entity.getLocation());
            s.setJobArea(entity.getLocation());
            s.setExperience(entity.getExperience());
            s.setDegree(entity.getDegree());
            s.setIndustry(entity.getIndustry());
            s.setCompanyScale(entity.getCompanyScale());
            s.setHrName(entity.getHrName());
            s.setHrTitle(entity.getHrTitle());
            return s;
        }

        public String effectiveSalary() {
            return firstNonBlank(salaryText, salary);
        }

        public String effectiveLocation() {
            return firstNonBlank(location, jobArea);
        }

        public String effectiveCompanyScale() {
            return firstNonBlank(companyScale, companySize);
        }
    }

    /** 过滤结果 */
    public static class FilterResult {
        public final boolean passed;
        public final String category;
        public final String reason;

        public FilterResult(boolean passed, String category, String reason) {
            this.passed = passed;
            this.category = category;
            this.reason = reason == null ? "" : reason;
        }

        public static FilterResult pass() {
            return new FilterResult(true, null, "");
        }

        public static FilterResult reject(String category, String reason) {
            return new FilterResult(false, category, reason);
        }

        public static FilterResult reject(String reason) {
            return new FilterResult(false, null, reason);
        }

        public boolean isPassed() {
            return passed;
        }

        public boolean getPassed() {
            return passed;
        }

        public boolean passed() {
            return passed;
        }

        public String getCategory() {
            return category;
        }

        public String getReason() {
            return reason;
        }

        public String reason() {
            return reason;
        }

        @Override
        public String toString() {
            return "FilterResult{passed=" + passed + ", category=" + category + ", reason='" + reason + "'}";
        }
    }

    /**
     * 统一过滤入口：兼容 ZhilianJobSnapshot 与 ZhilianJobDataEntity（也支持 null 直接放行）。
     */
    public static FilterResult filter(Object jobOrEntity, ZhilianConfig config) {
        if (jobOrEntity == null || config == null) return FilterResult.pass();
        ZhilianJobSnapshot job;
        if (jobOrEntity instanceof ZhilianJobSnapshot s) {
            job = s;
        } else if (jobOrEntity instanceof ZhilianJobDataEntity e) {
            job = ZhilianJobSnapshot.fromEntity(e);
        } else {
            return FilterResult.pass();
        }
        return doFilter(job, config);
    }

    private static FilterResult doFilter(ZhilianJobSnapshot job, ZhilianConfig config) {
        // 1. 黑名单过滤：公司 -> HR -> 岗位
        String companyTerm = findMatchedTerm(splitList(config.getBlackCompanies()), job.getCompanyName());
        if (companyTerm != null) {
            return FilterResult.reject(CATEGORY_COMPANY_BLACKLIST,
                    "公司黑名单命中（关键词：" + companyTerm + "，公司：" + safe(job.getCompanyName()) + "）");
        }
        String hrTerm = findMatchedTerm(splitList(config.getBlackRecruiters()), job.getHrName(), job.getHrTitle());
        if (hrTerm != null) {
            return FilterResult.reject(CATEGORY_RECRUITER_BLACKLIST,
                    "HR黑名单命中（关键词：" + hrTerm + "，HR：" + safe(job.getHrName())
                            + "，职位：" + safe(job.getHrTitle()) + "）");
        }
        String jobTerm = findMatchedTerm(splitList(config.getBlackJobs()), job.getJobTitle());
        if (jobTerm != null) {
            return FilterResult.reject(CATEGORY_JOB_BLACKLIST,
                    "岗位黑名单命中（关键词：" + jobTerm + "，岗位：" + safe(job.getJobTitle()) + "）");
        }

        // 2. 城市兜底过滤
        String cityName = config.getCityName();
        if (cityName != null && !isUnlimitedCity(cityName)) {
            String wantCity = normalizeCity(cityName);
            String location = job.effectiveLocation();
            String area = normalizeCity(location);
            if (!wantCity.isEmpty() && !area.isEmpty()
                    && !area.contains(wantCity) && !wantCity.contains(area)) {
                return FilterResult.reject(CATEGORY_CITY,
                        "城市不符（岗位：" + safe(location) + "，要求：" + cityName.trim() + "）");
            }
        }

        // 3. 工作经验过滤
        if (!isExperienceUnlimited(job.getExperience())) {
            double[] jobRange = parseExperienceRange(job.getExperience());
            List<double[]> userRanges = resolveExperienceRanges(config.getExperience());
            if (jobRange != null && !userRanges.isEmpty()) {
                boolean matched = false;
                for (double[] userRange : userRanges) {
                    if (experienceRangesOverlap(jobRange, userRange)) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    return FilterResult.reject(CATEGORY_EXPERIENCE,
                            "工作经验不符（岗位：" + safe(job.getExperience())
                                    + "，要求：" + safe(config.getExperience()) + "）");
                }
            }
        }

        // 4. 学历要求过滤
        if (!isDegreeUnlimited(job.getDegree())) {
            Set<String> jobDegrees = parseDegreeCodes(job.getDegree());
            jobDegrees.remove("不限");
            Set<Integer> allowedLevels = resolveDegreeLevels(config.getDegree());
            if (!jobDegrees.isEmpty() && !allowedLevels.isEmpty()) {
                String normJobDegree = normalizeMatch(job.getDegree());
                boolean requiresAtLeast = normJobDegree.contains("及以上") || normJobDegree.contains("以上");
                int maxAllowedLevel = allowedLevels.stream().max(Integer::compareTo).orElse(0);
                boolean matched = false;
                for (String code : jobDegrees) {
                    int level = degreeLevel(code);
                    if (level <= 0) continue;
                    if (requiresAtLeast ? maxAllowedLevel >= level : allowedLevels.contains(level)) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    return FilterResult.reject(CATEGORY_DEGREE,
                            "学历要求不符（岗位：" + safe(job.getDegree())
                                    + "，要求：" + safe(config.getDegree()) + "）");
                }
            }
        }

        // 5. 公司行业过滤
        List<String> industries = resolveFilterValues(config.getIndustry());
        if (!industries.isEmpty()) {
            String jobIndustry = normalizeMatch(job.getIndustry());
            if (!jobIndustry.isEmpty() && !jobIndustry.contains("不限")) {
                boolean matched = false;
                for (String item : industries) {
                    String want = normalizeMatch(item);
                    if (!want.isEmpty() && (jobIndustry.contains(want) || want.contains(jobIndustry))) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    return FilterResult.reject(CATEGORY_INDUSTRY,
                            "公司行业不符（岗位：" + safe(job.getIndustry())
                                    + "，要求：" + safe(config.getIndustry()) + "）");
                }
            }
        }

        // 6. 公司规模过滤
        List<String> scales = resolveFilterValues(config.getScale());
        if (!scales.isEmpty()) {
            String jobScale = job.effectiveCompanyScale();
            String normScale = normalizeMatch(jobScale);
            if (!normScale.isEmpty() && !normScale.contains("不限")) {
                double[] jobScaleRange = parseScaleRange(jobScale);
                boolean matched = false;
                for (String scale : scales) {
                    if (matchScale(scale, jobScale, jobScaleRange)) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    return FilterResult.reject(CATEGORY_SCALE,
                            "公司规模不符（岗位：" + safe(jobScale)
                                    + "，要求：" + safe(config.getScale()) + "）");
                }
            }
        }

        // 7. 期望薪资过滤
        double[] expected = parseExpectedSalaryRange(config.getExpectedSalary());
        if (expected != null) {
            double[] actual = ZhilianService.parseMonthlySalaryKRange(job.effectiveSalary());
            if (actual == null || actual[1] < expected[0] || actual[0] > expected[1]) {
                return FilterResult.reject(CATEGORY_SALARY,
                        "期望薪资不符（岗位薪资：" + safe(job.effectiveSalary())
                                + "，期望：" + safe(config.getExpectedSalary()) + "K/月）");
            }
        }

        return FilterResult.pass();
    }

    /** 卡片可见文本黑名单兜底检查 */
    public static FilterResult filterCardText(String cardText, ZhilianConfig config) {
        if (cardText == null || cardText.trim().isEmpty() || config == null) return FilterResult.pass();
        String companyTerm = findMatchedTerm(splitList(config.getBlackCompanies()), cardText);
        if (companyTerm != null) {
            return FilterResult.reject(CATEGORY_COMPANY_BLACKLIST, "公司黑名单命中（关键词：" + companyTerm + "）");
        }
        String hrTerm = findMatchedTerm(splitList(config.getBlackRecruiters()), cardText);
        if (hrTerm != null) {
            return FilterResult.reject(CATEGORY_RECRUITER_BLACKLIST, "HR黑名单命中（关键词：" + hrTerm + "）");
        }
        String jobTerm = findMatchedTerm(splitList(config.getBlackJobs()), cardText);
        if (jobTerm != null) {
            return FilterResult.reject(CATEGORY_JOB_BLACKLIST, "岗位黑名单命中（关键词：" + jobTerm + "）");
        }
        return FilterResult.pass();
    }

    // ==================== 文本工具 ====================

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.trim().isEmpty()) return a;
        return b;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    static String normalizeMatch(String text) {
        if (text == null) return "";
        return text.replaceAll("[\\s\\u3000]+", "").toLowerCase(Locale.ROOT);
    }

    private static boolean isUnlimitedCity(String city) {
        String s = normalizeCity(city);
        return s.isEmpty() || s.equals("0") || s.contains("不限") || s.contains("全国");
    }

    private static String normalizeCity(String city) {
        if (city == null) return "";
        String s = normalizeMatch(city);
        if (s.length() > 1 && s.endsWith("市")) s = s.substring(0, s.length() - 1);
        return s;
    }

    static List<String> splitList(String raw) {
        if (raw == null) return Collections.emptyList();
        String s = raw.trim();
        if (s.isEmpty()) return Collections.emptyList();
        if (s.startsWith("[") && s.endsWith("]")) s = s.substring(1, s.length() - 1);
        if (s.trim().isEmpty()) return Collections.emptyList();
        List<String> result = new ArrayList<>();
        for (String part : s.split("[,，;；\\n\\r、]")) {
            String t = part.trim().replaceAll("^[\"']|[\"']$", "").trim();
            if (!t.isEmpty()) result.add(t);
        }
        return result;
    }

    static List<String> resolveFilterValues(String raw) {
        List<String> result = new ArrayList<>();
        for (String item : splitList(raw)) {
            String norm = normalizeMatch(item);
            if (norm.isEmpty() || norm.equals("0") || norm.contains("不限")) continue;
            result.add(item);
        }
        return result;
    }

    static String findMatchedTerm(Collection<String> patterns, String... texts) {
        if (patterns == null || patterns.isEmpty() || texts == null) return null;
        for (String p : patterns) {
            String np = normalizeMatch(p);
            if (np.isEmpty()) continue;
            for (String t : texts) {
                String nt = normalizeMatch(t);
                if (!nt.isEmpty() && nt.contains(np)) return p.trim();
            }
        }
        return null;
    }

    // ==================== 工作经验 ====================

    static boolean isExperienceUnlimited(String raw) {
        if (raw == null) return true;
        String s = normalizeMatch(raw)
                .replace('－', '-').replace('～', '~').replace('—', '-');
        if (s.isEmpty() || s.equals("0")) return true;
        return s.contains("不限") || s.contains("无需经验") || s.contains("无经验")
                || s.contains("不要求") || s.contains("无要求");
    }

    static double[] parseExperienceRange(String raw) {
        if (isExperienceUnlimited(raw)) return null;
        String s = normalizeMatch(raw)
                .replace('－', '-').replace('～', '~').replace('—', '-');
        if (s.contains("在校") || s.contains("应届") || s.contains("实习")) {
            return new double[]{0, 0};
        }
        Matcher within = Pattern.compile("(\\d+(?:\\.\\d+)?)年?(?:以内|以下|内)").matcher(s);
        if (within.find()) {
            return new double[]{0, parseDoubleSafe(within.group(1), 1)};
        }
        Matcher range = Pattern.compile("(\\d+(?:\\.\\d+)?)年?[-~至到](\\d+(?:\\.\\d+)?)年?").matcher(s);
        if (range.find()) {
            double lo = parseDoubleSafe(range.group(1), 0);
            double hi = parseDoubleSafe(range.group(2), 0);
            if (hi < lo) {
                double tmp = lo;
                lo = hi;
                hi = tmp;
            }
            return new double[]{lo, hi};
        }
        Matcher above = Pattern.compile("(\\d+(?:\\.\\d+)?)年?(?:及以上|以上|起)").matcher(s);
        if (above.find()) {
            return new double[]{parseDoubleSafe(above.group(1), 0), Double.POSITIVE_INFINITY};
        }
        Matcher single = Pattern.compile("(\\d+(?:\\.\\d+)?)").matcher(s);
        if (single.find()) {
            double n = parseDoubleSafe(single.group(1), 0);
            return new double[]{n, n + 1};
        }
        return null;
    }

    static List<double[]> resolveExperienceRanges(String raw) {
        List<double[]> ranges = new ArrayList<>();
        for (String item : splitList(raw)) {
            if (isExperienceUnlimited(item)) continue;
            double[] range = parseExperienceRange(item);
            if (range != null) ranges.add(range);
        }
        return ranges;
    }

    static boolean experienceRangesOverlap(double[] a, double[] b) {
        if (a == null || b == null) return false;
        double aLo = a[0];
        double aHi = a[1];
        double bLo = b[0];
        double bHi = b[1];
        if (aHi <= aLo) aHi = aLo + 0.5;
        if (bHi <= bLo) bHi = bLo + 0.5;
        return Math.max(aLo, bLo) < Math.min(aHi, bHi);
    }

    private static double parseDoubleSafe(String text, double fallback) {
        try {
            return Double.parseDouble(text);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    // ==================== 学历 ====================

    static boolean isDegreeUnlimited(String raw) {
        if (raw == null) return true;
        String s = normalizeMatch(raw);
        return s.isEmpty() || s.equals("0") || s.contains("不限") || s.contains("不要求") || s.contains("无要求");
    }

    static Set<String> parseDegreeCodes(String raw) {
        Set<String> result = new LinkedHashSet<>();
        if (raw == null) return result;
        String s = normalizeMatch(raw);
        if (s.isEmpty()) return result;
        if (s.equals("0") || s.contains("不限") || s.contains("不要求") || s.contains("无要求")) {
            result.add("不限");
            return result;
        }
        if (s.contains("博士")) result.add("博士");
        if (s.contains("硕士") || s.contains("研究生")) result.add("硕士");
        if (s.contains("本科") || s.contains("学士")) result.add("本科");
        if (s.contains("大专") || s.contains("专科")) result.add("大专");
        if (s.contains("中专") || s.contains("中技") || s.contains("技校")) result.add("中专");
        if (s.contains("高中")) result.add("高中");
        if (s.contains("初中")) result.add("初中");
        return result;
    }

    static int degreeLevel(String code) {
        if (code == null) return 0;
        switch (code) {
            case "初中": return 1;
            case "高中":
            case "中专": return 2;
            case "大专": return 3;
            case "本科": return 4;
            case "硕士": return 5;
            case "博士": return 6;
            default: return 0;
        }
    }

    static Set<Integer> resolveDegreeLevels(String raw) {
        Set<Integer> allowed = new LinkedHashSet<>();
        for (String item : splitList(raw)) {
            if (isDegreeUnlimited(item)) continue;
            for (String code : parseDegreeCodes(item)) {
                if ("不限".equals(code)) continue;
                int level = degreeLevel(code);
                if (level > 0) allowed.add(level);
            }
        }
        return allowed;
    }

    // ==================== 公司规模 ====================

    static double[] parseScaleRange(String raw) {
        if (raw == null) return null;
        String s = normalizeMatch(raw).replace("名", "").replace("人", "");
        if (s.isEmpty() || s.contains("不限")) return null;
        s = s.replace('－', '-').replace('～', '~').replace('—', '-');
        List<Double> nums = new ArrayList<>();
        Matcher m = NUMBER_PATTERN.matcher(s);
        while (m.find() && nums.size() < 2) nums.add(Double.parseDouble(m.group()));
        if (nums.isEmpty()) return null;
        double first = nums.get(0);
        if (s.contains("以上") || s.contains("起")) return new double[]{first, Double.POSITIVE_INFINITY};
        if (s.contains("以下") || s.contains("以内") || s.contains("少于") || s.contains("小于")) {
            return new double[]{0, first};
        }
        if (nums.size() >= 2) {
            return new double[]{Math.min(first, nums.get(1)), Math.max(first, nums.get(1))};
        }
        return new double[]{first, first};
    }

    private static boolean matchScale(String configured, String jobScale, double[] jobRange) {
        if (jobScale == null || jobScale.trim().isEmpty()) return false;
        double[] cfgRange = parseScaleRange(configured);
        if (cfgRange != null && jobRange != null) {
            if (jobRange[1] >= cfgRange[0] && jobRange[0] <= cfgRange[1]) return true;
        }
        String want = normalizeMatch(configured);
        String have = normalizeMatch(jobScale);
        return !want.isEmpty() && !have.isEmpty() && (have.contains(want) || want.contains(have));
    }

    // ==================== 期望薪资 ====================

    /** 解析期望薪资配置为 K/月 区间；默认单位 K/月，兼容带 K/千/万/元 后缀 */
    public static double[] parseExpectedSalaryRange(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || s.contains("不限") || s.contains("面议")) return null;
        s = s.replaceAll("[\\s\\u3000]+", "")
                .replace('－', '-').replace('—', '-').replace('–', '-')
                .replace('～', '~').replace('~', '-')
                .replace("至", "-").replace("到", "-");
        List<Double> nums = new ArrayList<>();
        Matcher m = NUMBER_PATTERN.matcher(s);
        while (m.find() && nums.size() < 2) nums.add(Double.parseDouble(m.group()));
        if (nums.isEmpty()) return null;
        boolean hasWan = s.contains("万");
        boolean hasYuan = s.contains("元");
        double factor = hasWan ? 10.0 : (hasYuan || nums.get(0) > 200 ? 1.0 / 1000.0 : 1.0);
        double lo = nums.get(0) * factor;
        double hi;
        boolean explicitRange = s.matches(".*\\d\\s*-\\s*\\d.*");
        if (nums.size() >= 2 && explicitRange) {
            hi = nums.get(1) * factor;
        } else if (s.contains("以下") || s.contains("以内")) {
            lo = 0;
            hi = nums.get(0) * factor;
        } else if (s.contains("以上") || s.contains("+") || s.endsWith("起")) {
            hi = Double.POSITIVE_INFINITY;
        } else {
            hi = lo;
        }
        if (lo > hi && hi != Double.POSITIVE_INFINITY) {
            double tmp = lo;
            lo = hi;
            hi = tmp;
        }
        return new double[]{lo, hi};
    }

    /** 解析岗位薪资为 K/月 区间 */
    public static double[] parseSalaryRange(String raw) {
        return ZhilianService.parseMonthlySalaryKRange(raw);
    }
}
