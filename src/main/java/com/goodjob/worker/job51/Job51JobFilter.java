// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.job51;

import com.goodjob.application.entity.Job51Entity;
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
 * 51job 岗位本地强过滤器。
 * <p>
 * 在勾选岗位前统一执行黑名单（公司 / HR / 岗位）、工作经验、学历、行业、
 * 公司规模与期望薪资过滤，返回统一的过滤结果，便于投递主流程跳过不符合条件的岗位。
 */
public final class Job51JobFilter {

    /** 过滤分类常量，便于日志与单元测试断言 */
    public static final String CATEGORY_JOB_BLACKLIST = "岗位黑名单";
    public static final String CATEGORY_COMPANY_BLACKLIST = "公司黑名单";
    public static final String CATEGORY_RECRUITER_BLACKLIST = "HR黑名单";
    public static final String CATEGORY_CITY = "城市不符";
    public static final String CATEGORY_EXPERIENCE = "经验不符";
    public static final String CATEGORY_DEGREE = "学历不符";
    public static final String CATEGORY_INDUSTRY = "行业不符";
    public static final String CATEGORY_SCALE = "公司规模不符";
    public static final String CATEGORY_SALARY = "薪资不符";

    /** 日薪折算月薪时使用的月均工作日（与 Boss 过滤口径保持一致） */
    private static final double WORK_DAYS_PER_MONTH = 21.75;

    /** 数字提取正则（支持小数） */
    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\d+(?:\\.\\d+)?");

    /** 经验区间正则：1-3年 / 3~5年 / 5至10年 等（支持小数） */
    private static final Pattern EXPERIENCE_RANGE_PATTERN =
            Pattern.compile("(\\d+(?:\\.\\d+)?)[-~至到](\\d+(?:\\.\\d+)?)年");

    /** 经验“N年以上”正则：2年以上 / 10年以上 等 */
    private static final Pattern EXPERIENCE_ABOVE_PATTERN =
            Pattern.compile("(\\d+(?:\\.\\d+)?)年(?:及)?以上");

    /** 经验“N年以内/以下”正则：1年以内 / 1年以下 等 */
    private static final Pattern EXPERIENCE_BELOW_PATTERN =
            Pattern.compile("(\\d+(?:\\.\\d+)?)年(?:及)?(?:以内|以下)");

    /** 经验“N年经验”或“N年”正则：2年经验 / 5年 等，按 [N, N+1) 处理 */
    private static final Pattern EXPERIENCE_SINGLE_YEAR_PATTERN =
            Pattern.compile("(\\d+(?:\\.\\d+)?)年");

    /** 经验区间上限“无上限”的哨兵值（用于 10年以上 / 2年以上 等开放区间） */
    private static final double EXPERIENCE_UPPER_OPEN = 99.0;

    private Job51JobFilter() {
    }

    // ==================== 数据模型 ====================

    /**
     * 51job 岗位快照：承载过滤所需的岗位标题、公司名、薪资、经验、学历、行业、规模与 HR 信息。
     */
    @Data
    public static class Job51JobSnapshot {
        /** 岗位 ID */
        private Long jobId;
        /** 岗位标题 */
        private String jobTitle;
        /** 公司名称 */
        private String companyName;
        /** 薪资文本（如 1-1.5万/月、15-25K） */
        private String salaryText;
        /** 工作经验要求（如 1-3年） */
        private String experience;
        /** 学历要求（如 本科） */
        private String degree;
        /** 公司行业 */
        private String industry;
        /** 公司规模（如 1000-5000人） */
        private String companySize;
        /** HR 姓名 */
        private String hrName;
        /** HR 称呼/职位 */
        private String hrTitle;
        /** 工作地点（如 福州·鼓楼区） */
        private String jobArea;

        /** 从数据库实体转换为过滤快照 */
        public static Job51JobSnapshot fromEntity(Job51Entity entity) {
            if (entity == null) {
                return null;
            }
            Job51JobSnapshot snapshot = new Job51JobSnapshot();
            snapshot.setJobId(entity.getJobId());
            snapshot.setJobTitle(entity.getJobTitle());
            snapshot.setCompanyName(entity.getCompName());
            snapshot.setSalaryText(entity.getJobSalaryText());
            snapshot.setExperience(entity.getJobExpReq());
            snapshot.setDegree(entity.getJobEduReq());
            snapshot.setIndustry(entity.getCompIndustry());
            snapshot.setCompanySize(entity.getCompScale());
            snapshot.setHrName(entity.getHrName());
            snapshot.setHrTitle(entity.getHrTitle());
            snapshot.setJobArea(entity.getJobArea());
            return snapshot;
        }
    }

    /**
     * 过滤结果：passed=true 表示放行，false 表示拦截；reason 为中文拦截原因。
     */
    public static class FilterResult {
        /** 是否通过过滤 */
        public final boolean passed;
        /** 拦截原因（通过时为空字符串） */
        public final String reason;
        /** 拦截分类（通过时为 null） */
        public final String category;

        private FilterResult(boolean passed, String reason, String category) {
            this.passed = passed;
            this.reason = reason;
            this.category = category;
        }

        /** 构造放行结果 */
        public static FilterResult pass() {
            return new FilterResult(true, "", null);
        }

        /** 构造拦截结果 */
        public static FilterResult reject(String category, String reason) {
            return new FilterResult(false, reason, category);
        }

        public boolean isPassed() {
            return passed;
        }

        public boolean getPassed() {
            return passed;
        }

        public String getReason() {
            return reason;
        }

        public String getCategory() {
            return category;
        }

        @Override
        public String toString() {
            return "FilterResult{passed=" + passed + ", category=" + category + ", reason='" + reason + "'}";
        }
    }

    /** 薪资区间（单位 K/月） */
    public record SalaryRange(double minK, double maxK) {
        /** 判断两个闭区间是否存在交集 */
        public boolean overlaps(double otherMin, double otherMax) {
            return maxK >= otherMin && minK <= otherMax;
        }
    }

    // ==================== 文本归一化与黑名单 ====================

    /**
     * 归一化文本：去除首尾空白、全部空白字符、转小写，用于大小写/空白不敏感匹配。
     */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.trim()
                .toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\u3000]+", "")
                .replace('－', '-')
                .replace('～', '~');
    }

    /**
     * 在多个待检查文本中查找命中的黑名单词条，返回原始词条（去首尾空白）；未命中返回 null。
     */
    public static String findMatchedTerm(Collection<String> patterns, String... texts) {
        if (patterns == null || patterns.isEmpty() || texts == null) {
            return null;
        }
        for (String pattern : patterns) {
            if (pattern == null) {
                continue;
            }
            String normalizedPattern = normalize(pattern);
            if (normalizedPattern.isEmpty()) {
                continue;
            }
            for (String text : texts) {
                String normalizedText = normalize(text);
                if (!normalizedText.isEmpty() && normalizedText.contains(normalizedPattern)) {
                    return pattern.trim();
                }
            }
        }
        return null;
    }

    /** 判断任意文本是否命中黑名单 */
    public static boolean matchesBlacklist(Collection<String> patterns, String... texts) {
        return findMatchedTerm(patterns, texts) != null;
    }

    // ==================== 工作经验 ====================

    /**
     * 判断经验文本是否表示“不限制/无要求”。
     * 空值、包含「不限」「经验不限」「无需经验」「不要求」时视为不限制。
     */
    public static boolean isExperienceUnrestricted(String raw) {
        String s = normalize(raw);
        if (s.isEmpty()) {
            return true;
        }
        return s.contains("不限") || s.contains("无需经验") || s.contains("无经验")
                || s.contains("不要求") || s.contains("无需");
    }

    /**
     * 将经验文本解析为半开数值区间 [min, max)，单位为“年”。
     * <ul>
     *     <li>空值 / 不限 / 无需经验 / 不要求 → 返回 null（不限制）；</li>
     *     <li>在校/应届/实习 → [0, 1)；</li>
     *     <li>1年以内 / 1年以下 → [0, 1)；</li>
     *     <li>1-3年 → [1, 3)、3-5年 → [3, 5)、5-10年 → [5, 10)；</li>
     *     <li>10年以上 → [10, 99]、2年以上 → [2, 99]；</li>
     *     <li>2年经验 → [2, 3)、5年 → [5, 6)。</li>
     * </ul>
     * 无法识别的文本返回 null（按不限制处理，避免误杀）。
     */
    public static double[] parseExperienceRange(String raw) {
        if (isExperienceUnrestricted(raw)) {
            return null;
        }
        String s = normalize(raw);
        // 在校 / 应届 / 实习统一视为 [0, 1)
        if (s.contains("在校") || s.contains("应届") || s.contains("实习")) {
            return new double[]{0, 1};
        }
        // N年以内 / N年以下 -> [0, N)
        Matcher below = EXPERIENCE_BELOW_PATTERN.matcher(s);
        if (below.find()) {
            double upper = parseDoubleSafe(below.group(1), 1);
            return new double[]{0, upper};
        }
        // N年以上 -> [N, 99]
        Matcher above = EXPERIENCE_ABOVE_PATTERN.matcher(s);
        if (above.find()) {
            double lower = parseDoubleSafe(above.group(1), 0);
            double upper = Math.max(EXPERIENCE_UPPER_OPEN, lower + 1);
            return new double[]{lower, upper};
        }
        // N-M年 -> [N, M)
        Matcher range = EXPERIENCE_RANGE_PATTERN.matcher(s);
        if (range.find()) {
            double lower = parseDoubleSafe(range.group(1), 0);
            double upper = parseDoubleSafe(range.group(2), lower + 1);
            if (upper <= lower) {
                upper = lower + 1;
            }
            return new double[]{lower, upper};
        }
        // N年经验 / N年 -> [N, N+1)
        Matcher single = EXPERIENCE_SINGLE_YEAR_PATTERN.matcher(s);
        if (single.find()) {
            double lower = parseDoubleSafe(single.group(1), 0);
            return new double[]{lower, lower + 1};
        }
        return null;
    }

    /** 安全解析 double，失败时返回默认值 */
    private static double parseDoubleSafe(String text, double fallback) {
        try {
            return Double.parseDouble(text);
        } catch (Exception e) {
            return fallback;
        }
    }

    /**
     * 将经验文本归一化为标准标签。
     * 兼容：无需经验 / 经验不限 / 在校生/应届生 / 1年以内 / 1-3年 / 3-5年 / 5-10年 / 10年以上 / 2年以上 / 2年经验。
     */
    public static String canonicalExperience(String raw) {
        String s = normalize(raw);
        if (s.isEmpty()) {
            return "";
        }
        // 无经验要求
        if (isExperienceUnrestricted(raw)) {
            return "经验不限";
        }
        // 在校生 / 应届生 / 实习
        if (s.contains("在校") || s.contains("应届") || s.contains("实习")) {
            return "在校生/应届生";
        }
        // N年以内 / N年以下
        Matcher below = EXPERIENCE_BELOW_PATTERN.matcher(s);
        if (below.find()) {
            return below.group(1) + "年以内";
        }
        // N年以上（含 10年以上、2年以上 等）
        Matcher above = EXPERIENCE_ABOVE_PATTERN.matcher(s);
        if (above.find()) {
            return above.group(1) + "年以上";
        }
        // 数字区间：1-3年 / 3-5年 / 5-10年 / 2-10年 / 3-6年 等
        Matcher matcher = EXPERIENCE_RANGE_PATTERN.matcher(s);
        if (matcher.find()) {
            return matcher.group(1) + "-" + matcher.group(2) + "年";
        }
        // 单一年份：2年经验 / 5年 -> N-N+1年
        Matcher single = EXPERIENCE_SINGLE_YEAR_PATTERN.matcher(s);
        if (single.find()) {
            double lower = parseDoubleSafe(single.group(1), 0);
            return formatNumber(lower) + "-" + formatNumber(lower + 1) + "年";
        }
        // 其他无法识别的写法保留原值，避免误判为匹配
        return s;
    }

    /** 格式化数字：整数去掉小数位，避免出现 2.0 这样的展示 */
    private static String formatNumber(double value) {
        if (value == Math.rint(value)) {
            return String.valueOf((long) value);
        }
        return String.valueOf(value);
    }

    /**
     * 解析用户配置的经验列表为允许的标准标签集合；返回空集合表示不限制。
     * 混有 "不限"/"0" 与具体选项时忽略不限项，以具体选项为准。
     */
    public static Set<String> resolveExperienceAllowed(Collection<String> configured) {
        if (configured == null || configured.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> allowed = new LinkedHashSet<>();
        for (String raw : configured) {
            String s = normalize(raw);
            if (s.isEmpty() || s.equals("不限") || s.equals("0") || s.equals("全部") || s.equals("无限制")) {
                continue;
            }
            String canonical = canonicalExperience(raw);
            // “经验不限”本身表示不限制，不作为具体允许标签
            if (!canonical.isEmpty() && !"经验不限".equals(canonical)) {
                allowed.add(canonical);
            }
        }
        return allowed;
    }

    /**
     * 解析用户配置的经验列表为数值区间集合；返回空集合表示不限制。
     */
    public static List<double[]> resolveExperienceRanges(Collection<String> configured) {
        if (configured == null || configured.isEmpty()) {
            return Collections.emptyList();
        }
        List<double[]> ranges = new ArrayList<>();
        for (String raw : configured) {
            String s = normalize(raw);
            if (s.isEmpty() || s.equals("不限") || s.equals("0") || s.equals("全部") || s.equals("无限制")) {
                continue;
            }
            double[] range = parseExperienceRange(raw);
            if (range != null) {
                ranges.add(range);
            }
        }
        return ranges;
    }

    /**
     * 判断岗位经验是否满足配置要求：
     * 1) 配置为空/不限时始终通过；
     * 2) 岗位经验为空或包含「不限/无需经验/不要求」时直接放行；
     * 3) 岗位与用户任一选中区间存在交集即放行（半开区间 [min, max)）。
     */
    public static boolean isExperienceAccepted(String jobExperience, Collection<String> configured) {
        List<double[]> userRanges = resolveExperienceRanges(configured);
        if (userRanges.isEmpty()) {
            return true;
        }
        // 岗位经验为空/不限/无需经验/不要求 -> 直接放行
        if (isExperienceUnrestricted(jobExperience)) {
            return true;
        }
        double[] jobRange = parseExperienceRange(jobExperience);
        if (jobRange == null) {
            // 无法识别的写法保守放行，避免误杀
            return true;
        }
        for (double[] userRange : userRanges) {
            if (rangesOverlap(jobRange[0], jobRange[1], userRange[0], userRange[1])) {
                return true;
            }
        }
        return false;
    }

    /**
     * 半开区间交集判断：两个 [min, max) 区间存在正长度交集才算重叠。
     * 例如 [1, 3) 与 [3, 5) 端点重合但不重叠；[2, 99) 与 [3, 5) 重叠。
     */
    private static boolean rangesOverlap(double aMin, double aMax, double bMin, double bMax) {
        return Math.max(aMin, bMin) < Math.min(aMax, bMax);
    }

    // ==================== 学历要求 ====================

    /**
     * 判断学历文本是否表示“不限制/无要求”。
     * 空值、包含「不限」「不要求」时视为不限制。
     */
    public static boolean isDegreeUnrestricted(String raw) {
        String s = normalize(raw);
        if (s.isEmpty()) {
            return true;
        }
        return s.contains("不限") || s.contains("不要求") || s.contains("无要求");
    }

    /**
     * 将学历文本归一化为标准标签。
     * 兼容：学历不限 / 大专 / 本科 / 硕士 / 博士（同时兼容“及以上”“专科”“统招本科”“研究生”等常见写法）。
     */
    public static String canonicalDegree(String raw) {
        String s = normalize(raw);
        if (s.isEmpty()) {
            return "";
        }
        if (s.contains("不限") || s.contains("不要求") || s.contains("无要求")) {
            return "学历不限";
        }
        // 去掉“及以上/以上/统招/全日制”等修饰，便于与配置值对齐
        String base = s.replace("及以上", "").replace("以上", "")
                .replace("统招", "").replace("全日制", "");
        if (base.contains("博士")) {
            return "博士";
        }
        if (base.contains("硕士") || base.contains("研究生") || base.contains("mba")) {
            return "硕士";
        }
        if (base.contains("本科") || base.contains("学士")) {
            return "本科";
        }
        if (base.contains("大专") || base.contains("专科") || base.contains("高职")) {
            return "大专";
        }
        if (base.contains("高中") || base.contains("中专") || base.contains("中技")) {
            return "高中/中专";
        }
        return base;
    }

    /**
     * 解析用户配置的学历列表为允许的标准标签集合；返回空集合表示不限制。
     */
    public static Set<String> resolveDegreeAllowed(Collection<String> configured) {
        if (configured == null || configured.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> allowed = new LinkedHashSet<>();
        for (String raw : configured) {
            String s = normalize(raw);
            if (s.isEmpty() || s.equals("不限") || s.equals("学历不限") || s.equals("0")
                    || s.equals("全部") || s.equals("无限制")) {
                continue;
            }
            String canonical = canonicalDegree(raw);
            // “学历不限”本身表示不限制，不作为具体允许标签
            if (!canonical.isEmpty() && !"学历不限".equals(canonical)) {
                allowed.add(canonical);
            }
        }
        return allowed;
    }

    /**
     * 判断岗位学历要求是否满足配置：
     * 1) 配置为空/不限时始终通过；
     * 2) 岗位学历为空或包含「不限/不要求」时直接放行；
     * 3) 否则按归一化后的学历标签比对。
     */
    public static boolean isDegreeAccepted(String jobDegree, Collection<String> configured) {
        Set<String> allowed = resolveDegreeAllowed(configured);
        if (allowed.isEmpty()) {
            return true;
        }
        // 岗位学历为空/不限/不要求 -> 直接放行
        if (isDegreeUnrestricted(jobDegree)) {
            return true;
        }
        String jobCanonical = canonicalDegree(jobDegree);
        if (jobCanonical.isEmpty() || "学历不限".equals(jobCanonical)) {
            return true;
        }
        return allowed.contains(jobCanonical);
    }

    // ==================== 行业与公司规模 ====================

    /**
     * 解析行业/规模等文本配置列表，过滤空白与“不限/全部/0”等无效项。
     */
    public static Set<String> resolveTextFilters(Collection<String> configured) {
        if (configured == null || configured.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> allowed = new LinkedHashSet<>();
        for (String raw : configured) {
            String s = normalize(raw);
            if (s.isEmpty() || s.equals("不限") || s.equals("0") || s.equals("全部") || s.equals("无限制")) {
                continue;
            }
            allowed.add(s);
        }
        return allowed;
    }

    /**
     * 判断岗位文本字段（行业/规模）是否满足配置；配置为空/不限时始终通过。
     * 采用双向包含匹配：既支持配置“互联网”命中岗位“互联网/电子商务”，
     * 也支持配置“互联网/电子商务”命中岗位“互联网”。
     */
    public static boolean isTextAccepted(String jobValue, Collection<String> configured) {
        Set<String> allowed = resolveTextFilters(configured);
        if (allowed.isEmpty()) {
            return true;
        }
        String jobNormalized = normalize(jobValue);
        if (jobNormalized.isEmpty()) {
            return false;
        }
        for (String term : allowed) {
            if (jobNormalized.contains(term) || term.contains(jobNormalized)) {
                return true;
            }
        }
        return false;
    }

    // ==================== 薪资解析与匹配 ====================

    /** 兼容 51job 可能出现的加密字体字符（\uE8F0-\uE8F9 映射为数字 0-9） */
    private static String decodeSalaryFont(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            if (c >= '\uE8F0' && c <= '\uE8F9') {
                sb.append((char) ('0' + (c - '\uE8F0')));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 提取文本中最多两个数字，返回 [min, max]；没有数字返回 null */
    private static double[] extractNumbers(String text) {
        Matcher matcher = NUMBER_PATTERN.matcher(text);
        List<Double> numbers = new ArrayList<>();
        while (matcher.find() && numbers.size() < 2) {
            try {
                numbers.add(Double.parseDouble(matcher.group()));
            } catch (NumberFormatException ignored) {
                // 忽略单个数字解析失败
            }
        }
        if (numbers.isEmpty()) {
            return null;
        }
        double min = numbers.get(0);
        double max = numbers.size() > 1 ? numbers.get(1) : min;
        if (min > max) {
            double tmp = min;
            min = max;
            max = tmp;
        }
        return new double[]{min, max};
    }

    /**
     * 解析 51job 岗位薪资文本，统一折算为月薪 K 区间；面议或无法解析返回 null。
     * 支持：1-1.5万/月、1.5-2.5万·14薪、15-25万/年、8-12千/月、15-25K、200元/天、面议。
     */
    public static SalaryRange parseJobSalary(String raw) {
        if (raw == null) {
            return null;
        }
        String s = decodeSalaryFont(raw).trim();
        if (s.isEmpty() || s.contains("面议")) {
            return null;
        }
        // 统一空白与连接符，并去掉“14薪/13薪”等薪资月数后缀
        s = s.replaceAll("[\\s\\u3000]+", "")
                .replace('－', '-')
                .replace('～', '~')
                .replaceAll("\\d+薪", "")
                .replace("·", "");
        String lower = s.toLowerCase(Locale.ROOT);

        double[] nums = extractNumbers(s);
        if (nums == null) {
            return null;
        }
        double min = nums[0];
        double max = nums[1];

        boolean perDay = lower.contains("元/天") || lower.contains("/天")
                || lower.contains("每天") || lower.contains("日薪");
        boolean perYear = lower.contains("/年") || lower.contains("每年") || lower.contains("年薪");

        if (perDay) {
            // 日薪按 21.75 个工作日折算为月薪（K）
            return new SalaryRange(min * WORK_DAYS_PER_MONTH / 1000.0,
                    max * WORK_DAYS_PER_MONTH / 1000.0);
        }

        // 先确定单位到 K 的换算系数
        double factorK;
        if (lower.contains("万")) {
            factorK = 10.0;
        } else if (lower.contains("千") || lower.contains("k")) {
            factorK = 1.0;
        } else if (lower.contains("元")) {
            factorK = 1.0 / 1000.0;
        } else if (max > 200) {
            // 无单位但数值较大时按 元/月 处理
            factorK = 1.0 / 1000.0;
        } else {
            factorK = 1.0;
        }

        if (perYear) {
            // 年薪折算为月薪：先换算为 K/年，再除以 12
            factorK = factorK / 12.0;
        }
        return new SalaryRange(min * factorK, max * factorK);
    }

    /**
     * 解析期望薪资配置（如 "10-25"、"10-25K"、"10-25万"）；空/不限/面议返回 null 表示不限制。
     * 单个数值视为下限，上限不封顶。
     */
    public static SalaryRange parseExpectedSalary(String raw) {
        if (raw == null) {
            return null;
        }
        String s = decodeSalaryFont(raw).trim();
        if (s.isEmpty() || s.contains("面议") || s.contains("不限")) {
            return null;
        }
        s = s.replaceAll("[\\s\\u3000]+", "")
                .replace('－', '-')
                .replace('～', '~')
                .replace('—', '-')
                .replace("至", "-")
                .replace("到", "-")
                .replace('，', ',');
        boolean hasWan = s.contains("万");
        boolean singleAsOpen = s.endsWith("+") || s.contains("以上");
        double[] nums = extractNumbers(s);
        if (nums == null) {
            return null;
        }
        double min = nums[0];
        double max;
        if (nums.length < 2 || nums[0] == nums[1] && !s.matches(".*\\d[-~].*")) {
            // 仅配置了一个数值：默认作为下限，上限不封顶
            max = Double.POSITIVE_INFINITY;
        } else {
            max = nums[1];
        }
        if (singleAsOpen) {
            max = Double.POSITIVE_INFINITY;
        }
        double factor = hasWan ? 10.0 : 1.0;
        if (!hasWan && max != Double.POSITIVE_INFINITY && max > 200) {
            // 未写单位但数值明显是“元/月”
            factor = 1.0 / 1000.0;
        }
        double minK = min * factor;
        double maxK = max == Double.POSITIVE_INFINITY ? Double.POSITIVE_INFINITY : max * factor;
        if (minK > maxK) {
            double tmp = minK;
            minK = maxK;
            maxK = tmp;
        }
        return new SalaryRange(minK, maxK);
    }

    /**
     * 判断岗位薪资是否满足期望薪资区间：配置为空/不限时始终通过；
     * 岗位为面议/无法解析或与期望区间无交集时拦截。
     */
    public static boolean isSalaryAccepted(String jobSalaryText, String expectedSalary) {
        SalaryRange expected = parseExpectedSalary(expectedSalary);
        if (expected == null) {
            return true;
        }
        SalaryRange job = parseJobSalary(jobSalaryText);
        if (job == null) {
            return false;
        }
        return job.overlaps(expected.minK(), expected.maxK());
    }

    /** 51job 薪资档位编码（01-12）对应的月薪 K 区间 */
    private static final double[][] SALARY_TIER_RANGES = new double[][]{
            {0, 2},      // 01: 2千以下
            {2, 3},      // 02: 2-3千
            {3, 4.5},    // 03: 3-4.5千
            {4.5, 6},    // 04: 4.5-6千
            {6, 8},      // 05: 6-8千
            {8, 10},     // 06: 0.8-1万
            {10, 15},    // 07: 1-1.5万
            {15, 20},    // 08: 1.5-2万
            {20, 30},    // 09: 2-3万
            {30, 40},    // 10: 3-4万
            {40, 50},    // 11: 4-5万
            {50, 999}    // 12: 5万以上
    };

    /** 薪资档位上限“无上限”的哨兵值（5万以上） */
    private static final double SALARY_TIER_UPPER_OPEN = 999.0;

    /**
     * 解析单个 51job 薪资档位为月薪 K 区间。
     * 支持编码（"01".."12"，兼容 "001" 这类补零写法）以及中文档位名
     * （2千以下、2-3千、3-4.5千、4.5-6千、6-8千、0.8-1万、1-1.5万、
     * 1.5-2万、2-3万、3-4万、4-5万、5万以上）。
     * 空值 / 0 / 不限 / 无法解析返回 null。
     */
    public static SalaryRange parseSalaryTier(String raw) {
        if (raw == null) {
            return null;
        }
        String s = normalize(raw);
        if (s.isEmpty() || s.equals("0") || s.equals("00") || s.equals("不限")
                || s.equals("全部") || s.equals("无限制")) {
            return null;
        }
        // 1) 纯数字编码：01-12（兼容 001 等前导零写法）
        if (s.matches("\\d+")) {
            int code;
            try {
                code = Integer.parseInt(s);
            } catch (NumberFormatException e) {
                return null;
            }
            if (code < 1 || code > SALARY_TIER_RANGES.length) {
                return null;
            }
            double[] range = SALARY_TIER_RANGES[code - 1];
            return new SalaryRange(range[0], range[1]);
        }
        // 2) 中文档位名
        String text = s.replace("~", "-").replace("至", "-").replace("到", "-");
        double factorK = text.contains("万") ? 10.0 : 1.0;
        double[] nums = extractNumbers(text);
        if (nums == null) {
            return null;
        }
        if (text.contains("以下")) {
            // 如 “2千以下” -> [0, 2)
            return new SalaryRange(0, nums[0] * factorK);
        }
        if (text.contains("以上")) {
            // 如 “5万以上” -> [50, 999]
            return new SalaryRange(nums[0] * factorK, SALARY_TIER_UPPER_OPEN);
        }
        // 其余形如 “1-1.5万”“2-3千” 的区间文本直接复用岗位薪资解析
        return parseJobSalary(text);
    }

    /**
     * 解析用户配置的 51job 薪资档位列表为 K 区间列表；空/不限项忽略。
     */
    public static List<SalaryRange> resolveSalaryTiers(Collection<String> configured) {
        if (configured == null || configured.isEmpty()) {
            return Collections.emptyList();
        }
        List<SalaryRange> ranges = new ArrayList<>();
        for (String raw : configured) {
            SalaryRange range = parseSalaryTier(raw);
            if (range != null) {
                ranges.add(range);
            }
        }
        return ranges;
    }

    /**
     * 判断岗位薪资是否与任一 51job 薪资档位区间有交集。
     * 档位配置为空/不限时始终通过；岗位面议/无法解析时拦截。
     */
    public static boolean isSalaryAcceptedByTiers(String jobSalaryText, Collection<String> salaryTiers) {
        List<SalaryRange> tiers = resolveSalaryTiers(salaryTiers);
        if (tiers.isEmpty()) {
            return true;
        }
        SalaryRange job = parseJobSalary(jobSalaryText);
        if (job == null) {
            return false;
        }
        for (SalaryRange tier : tiers) {
            if (job.overlaps(tier.minK(), tier.maxK())) {
                return true;
            }
        }
        return false;
    }

    // ==================== 统一过滤入口 ====================

    /**
     * 对单个 51job 岗位执行本地强过滤。
     * <p>
     * 过滤顺序：岗位黑名单 → 公司黑名单 → HR 黑名单 → 工作经验 → 学历 →
     * 行业 → 公司规模 → 期望薪资。任一环节不通过立即返回拦截结果。
     *
     * @param job    岗位快照（可为空，为空时直接放行）
     * @param config 51job 配置（为空时直接放行）
     * @return 过滤结果
     */
    public static FilterResult filter(Job51JobSnapshot job, Job51Config config) {
        if (job == null || config == null) {
            return FilterResult.pass();
        }

        // 1. 岗位名称黑名单
        String jobTerm = findMatchedTerm(config.getBlackJobs(), job.getJobTitle());
        if (jobTerm != null) {
            return FilterResult.reject(CATEGORY_JOB_BLACKLIST,
                    "岗位黑名单命中（关键词：" + jobTerm + "）");
        }

        // 2. 公司名称黑名单
        String companyTerm = findMatchedTerm(config.getBlackCompanies(), job.getCompanyName());
        if (companyTerm != null) {
            return FilterResult.reject(CATEGORY_COMPANY_BLACKLIST,
                    "公司黑名单命中（关键词：" + companyTerm + "）");
        }

        // 3. HR 姓名/称呼黑名单
        String recruiterTerm = findMatchedTerm(config.getBlackRecruiters(),
                job.getHrName(), job.getHrTitle());
        if (recruiterTerm != null) {
            return FilterResult.reject(CATEGORY_RECRUITER_BLACKLIST,
                    "HR黑名单命中（关键词：" + recruiterTerm + "）");
        }

        // 3.5 城市过滤：51job 页面可能混入其他城市推荐岗位，按配置城市做本地兜底
        if (!isCityAccepted(job.getJobArea(), config.getCityNames())) {
            return FilterResult.reject(CATEGORY_CITY,
                    "城市不符（岗位：" + safe(job.getJobArea()) + "，要求："
                            + String.join("/", safeList(config.getCityNames())) + "）");
        }

        // 4. 工作经验过滤
        if (!isExperienceAccepted(job.getExperience(), config.getExperience())) {
            return FilterResult.reject(CATEGORY_EXPERIENCE,
                    "经验不符（岗位：" + safe(job.getExperience()) + "，要求："
                            + String.join("/", safeList(config.getExperience())) + "）");
        }

        // 5. 学历要求过滤
        if (!isDegreeAccepted(job.getDegree(), config.getDegree())) {
            return FilterResult.reject(CATEGORY_DEGREE,
                    "学历不符（岗位：" + safe(job.getDegree()) + "，要求："
                            + String.join("/", safeList(config.getDegree())) + "）");
        }

        // 6. 行业过滤
        if (!isTextAccepted(job.getIndustry(), config.getIndustry())) {
            return FilterResult.reject(CATEGORY_INDUSTRY,
                    "行业不符（岗位：" + safe(job.getIndustry()) + "，要求："
                            + String.join("/", safeList(config.getIndustry())) + "）");
        }

        // 7. 公司规模过滤
        if (!isTextAccepted(job.getCompanySize(), config.getScale())) {
            return FilterResult.reject(CATEGORY_SCALE,
                    "公司规模不符（岗位：" + safe(job.getCompanySize()) + "，要求："
                            + String.join("/", safeList(config.getScale())) + "）");
        }

        // 8. 薪资过滤：优先使用 expectedSalary（兼容旧配置），为空/不限时回退到 51job salary 档位
        SalaryRange expectedSalary = parseExpectedSalary(config.getExpectedSalary());
        if (expectedSalary != null) {
            if (!isSalaryAccepted(job.getSalaryText(), config.getExpectedSalary())) {
                return FilterResult.reject(CATEGORY_SALARY,
                        "薪资不符（岗位：" + safe(job.getSalaryText()) + "，要求："
                                + safe(config.getExpectedSalary()) + "K/月）");
            }
        } else if (!resolveSalaryTiers(config.getSalary()).isEmpty()) {
            if (!isSalaryAcceptedByTiers(job.getSalaryText(), config.getSalary())) {
                return FilterResult.reject(CATEGORY_SALARY,
                        "薪资不符（岗位：" + safe(job.getSalaryText()) + "，要求档位："
                                + String.join("/", safeList(config.getSalary())) + "）");
            }
        }

        return FilterResult.pass();
    }

    private static String normalizeCity(String city) {
        if (city == null) return "";
        String s = city.trim().replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        if (s.endsWith("市")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /** 岗位地点是否在配置城市内；未配置/全国/不限或岗位地点缺失时放行 */
    public static boolean isCityAccepted(String jobArea, Collection<String> allowedCities) {
        if (allowedCities == null || allowedCities.isEmpty()) return true;
        String area = normalizeCity(jobArea);
        if (area.isEmpty()) return true;
        for (String city : allowedCities) {
            String c = normalizeCity(city);
            if (c.isEmpty() || c.contains("全国") || c.equals("不限")) return true;
            if (area.contains(c) || c.contains(area)) return true;
        }
        return false;
    }

    private static String safe(String text) {
        return text == null ? "" : text;
    }

    private static List<String> safeList(List<String> list) {
        return list == null ? Collections.emptyList() : list;
    }
}
