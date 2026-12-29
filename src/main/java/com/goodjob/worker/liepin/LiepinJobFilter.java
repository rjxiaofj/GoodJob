// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.liepin;

import com.goodjob.application.entity.LiepinEntity;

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
 * 猎聘岗位本地强过滤器。
 * <p>
 * 在点击「聊一聊」之前，根据猎聘配置中的筛选条件对接口返回的岗位实体做本地过滤，
 * 覆盖：公司/HR/岗位黑名单、工作经验、学历要求、行业、公司规模与期望薪资。
 * 未配置某一项时该项不限制（直接放行）。
 */
public final class LiepinJobFilter {

    /** 经验不限的规范编码 */
    private static final String EXP_UNLIMITED = "101";

    private LiepinJobFilter() {
    }

    /**
     * 过滤结果：passed 表示是否通过，reason 为未通过时的清晰原因。
     */
    public static class FilterResult {
        /** 是否通过过滤 */
        public final boolean passed;
        /** 未通过原因（通过时为空字符串） */
        public final String reason;

        public FilterResult(boolean passed, String reason) {
            this.passed = passed;
            this.reason = reason == null ? "" : reason;
        }

        public static FilterResult pass() {
            return new FilterResult(true, "");
        }

        public static FilterResult reject(String reason) {
            return new FilterResult(false, reason);
        }

        public boolean isPassed() {
            return passed;
        }

        public boolean passed() {
            return passed;
        }

        public String getReason() {
            return reason;
        }

        public String reason() {
            return reason;
        }
    }

    /**
     * 对单个猎聘岗位执行本地过滤。
     *
     * @param entity 接口返回并缓存的岗位实体
     * @param config 猎聘运行配置
     * @return 过滤结果
     */
    public static FilterResult filter(LiepinEntity entity, LiepinConfig config) {
        // 无岗位信息或无配置时不做过滤，避免误拦截
        if (entity == null || config == null) {
            return FilterResult.pass();
        }

        // ==================== 1. 黑名单过滤 ====================
        // 公司黑名单：匹配公司名称
        String companyTerm = findMatchedTerm(splitList(config.getBlackCompanies()), entity.getCompName());
        if (companyTerm != null) {
            return FilterResult.reject("公司黑名单命中（关键词：" + companyTerm + "，公司：" + safe(entity.getCompName()) + "）");
        }
        // HR 黑名单：匹配 HR 姓名与 HR 职位
        String hrTerm = findMatchedTerm(splitList(config.getBlackRecruiters()), entity.getHrName(), entity.getHrTitle());
        if (hrTerm != null) {
            return FilterResult.reject("HR黑名单命中（关键词：" + hrTerm + "，HR：" + safe(entity.getHrName())
                    + "，职位：" + safe(entity.getHrTitle()) + "）");
        }
        // 岗位黑名单：匹配岗位名称
        String jobTerm = findMatchedTerm(splitList(config.getBlackJobs()), entity.getJobTitle());
        if (jobTerm != null) {
            return FilterResult.reject("岗位黑名单命中（关键词：" + jobTerm + "，岗位：" + safe(entity.getJobTitle()) + "）");
        }

        // ==================== 1.5 城市过滤 ====================
        // 猎聘搜索页在本地结果不足时会混入其他城市岗位，按配置城市名做本地兜底过滤。
        String cityName = config.getCityName();
        if (cityName != null && !cityName.trim().isEmpty()) {
            String wantCity = normalizeCity(cityName);
            String jobArea = entity.getJobArea();
            if (!wantCity.isEmpty() && !wantCity.contains("全国") && !wantCity.equals("不限")) {
                String area = normalizeCity(jobArea);
                if (!area.isEmpty() && !area.contains(wantCity) && !wantCity.contains(area)) {
                    return FilterResult.reject("城市不符（岗位：" + safe(jobArea) + "，要求：" + cityName.trim() + "）");
                }
            }
        }

        // ==================== 2. 工作经验过滤 ====================
        // 修复误杀：岗位经验为空或「经验不限/无需经验/不要求」时必须直接放行，任何经验都可投递
        if (!isExperienceUnlimited(entity.getJobExpReq())) {
            // 将岗位经验要求解析为半开区间 [min, max)，例如「1-3年」-> [1,3)
            double[] jobExpRange = parseExperienceRange(entity.getJobExpReq());
            if (jobExpRange != null) {
                // 将用户勾选的每个经验项解析为区间集合；集合为空表示用户未限制经验
                List<double[]> userExpRanges = resolveExperienceRanges(config.getExperience());
                if (!userExpRanges.isEmpty()) {
                    boolean expMatched = false;
                    for (double[] userRange : userExpRanges) {
                        // 任意一个用户区间与岗位区间有交集即放行
                        if (experienceRangesOverlap(jobExpRange, userRange)) {
                            expMatched = true;
                            break;
                        }
                    }
                    if (!expMatched) {
                        return FilterResult.reject("工作经验不符（岗位：" + safe(entity.getJobExpReq())
                                + "，要求：" + safe(config.getExperience()) + "）");
                    }
                }
            }
        }

        // ==================== 3. 学历要求过滤 ====================
        // 修复误杀：岗位学历为空或「学历不限/不限/不要求」时必须直接放行
        if (!isDegreeUnlimited(entity.getJobEduReq())) {
            Set<String> jobDegrees = parseDegreeCodes(entity.getJobEduReq());
            jobDegrees.remove("不限");
            if (!jobDegrees.isEmpty()) {
                Set<Integer> allowedDegreeLevels = resolveDegreeLevels(config.getDegree());
                if (!allowedDegreeLevels.isEmpty()) {
                    String normJobEdu = normalizeMatch(entity.getJobEduReq());
                    // 兼容「本科及以上」「大专及以上」等带下限语义的写法
                    boolean requiresAtLeast = normJobEdu.contains("及以上") || normJobEdu.contains("以上");
                    int maxAllowedLevel = 0;
                    for (Integer level : allowedDegreeLevels) {
                        if (level != null && level > maxAllowedLevel) {
                            maxAllowedLevel = level;
                        }
                    }
                    boolean degreeMatched = false;
                    for (String code : jobDegrees) {
                        int jobLevel = degreeLevel(code);
                        if (jobLevel <= 0) {
                            continue;
                        }
                        if (requiresAtLeast) {
                            // 岗位要求「X及以上」：用户勾选的最高学历达到该下限即可
                            if (maxAllowedLevel >= jobLevel) {
                                degreeMatched = true;
                                break;
                            }
                        } else if (allowedDegreeLevels.contains(jobLevel)) {
                            // 岗位为明确学历要求：与用户勾选学历等级精确匹配
                            degreeMatched = true;
                            break;
                        }
                    }
                    if (!degreeMatched) {
                        return FilterResult.reject("学历要求不符（岗位：" + safe(entity.getJobEduReq())
                                + "，要求：" + safe(config.getDegree()) + "）");
                    }
                }
            }
        }

        // ==================== 4. 公司行业过滤 ====================
        List<String> allowedIndustries = resolveFilterValues(config.getIndustry());
        if (!allowedIndustries.isEmpty()) {
            String jobIndustry = normalizeMatch(entity.getCompIndustry());
            // 岗位行业为空或「不限」时直接放行，避免误杀
            if (!jobIndustry.isEmpty() && !jobIndustry.contains("不限")) {
                boolean matched = false;
                for (String industry : allowedIndustries) {
                    String want = normalizeMatch(industry);
                    if (want.isEmpty()) continue;
                    // 双向包含匹配，兼容「互联网」与「互联网/电子商务」等写法
                    if (jobIndustry.contains(want) || want.contains(jobIndustry)) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    return FilterResult.reject("公司行业不符（岗位：" + safe(entity.getCompIndustry())
                            + "，要求：" + safe(config.getIndustry()) + "）");
                }
            }
        }

        // ==================== 5. 公司规模过滤 ====================
        List<String> allowedScales = resolveFilterValues(config.getScale());
        if (!allowedScales.isEmpty()) {
            String jobScale = entity.getCompScale();
            String normJobScale = normalizeMatch(jobScale);
            // 岗位规模为空或「不限」时直接放行，避免误杀
            if (!normJobScale.isEmpty() && !normJobScale.contains("不限")) {
                double[] jobScaleRange = parseScaleRange(jobScale);
                boolean matched = false;
                for (String scale : allowedScales) {
                    if (matchScale(scale, jobScale, jobScaleRange)) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    return FilterResult.reject("公司规模不符（岗位：" + safe(jobScale)
                            + "，要求：" + safe(config.getScale()) + "）");
                }
            }
        }

        // ==================== 6. 期望薪资过滤 ====================
        double[] expectedRange = parseSalaryRange(config.getExpectedSalary());
        if (expectedRange != null) {
            double[] jobSalaryRange = parseSalaryRange(entity.getJobSalaryText());
            // 岗位薪资为「面议」或无法解析时，配置了具体期望区间则拦截
            if (jobSalaryRange == null) {
                return FilterResult.reject("期望薪资不符（岗位薪资：" + safe(entity.getJobSalaryText())
                        + "，期望：" + safe(config.getExpectedSalary()) + "）");
            }
            // 两个区间存在交集才通过
            boolean overlap = jobSalaryRange[1] >= expectedRange[0] && jobSalaryRange[0] <= expectedRange[1];
            if (!overlap) {
                return FilterResult.reject("期望薪资不符（岗位：" + safe(entity.getJobSalaryText())
                        + "，期望：" + safe(config.getExpectedSalary()) + "）");
            }
        }

        return FilterResult.pass();
    }

    // ==================== 文本与列表处理 ====================

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    /**
     * 匹配归一化：去除所有空白并转小写（Locale.ROOT），实现大小写不敏感且忽略空格。
     */
    static String normalizeMatch(String text) {
        if (text == null) return "";
        return text.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    /**
     * 将配置项（逗号/中文逗号/分号/换行/顿号分隔，兼容 [a,b] 与带引号形式）拆分为列表。
     */
    private static String normalizeCity(String city) {
        if (city == null) return "";
        String s = city.trim().replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        if (s.endsWith("市")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /**
     * 接口元数据缺失时，用卡片可见文本兜底执行黑名单（公司/HR/岗位）检查，
     * 避免 apiEntity 为空时直接跳过过滤把黑名单岗位点进去。
     */
    public static FilterResult filterCardText(String cardText, LiepinConfig config) {
        if (cardText == null || cardText.trim().isEmpty() || config == null) {
            return FilterResult.pass();
        }
        String companyTerm = findMatchedTerm(splitList(config.getBlackCompanies()), cardText);
        if (companyTerm != null) {
            return FilterResult.reject("公司黑名单命中（关键词：" + companyTerm + "）");
        }
        String hrTerm = findMatchedTerm(splitList(config.getBlackRecruiters()), cardText);
        if (hrTerm != null) {
            return FilterResult.reject("HR黑名单命中（关键词：" + hrTerm + "）");
        }
        String jobTerm = findMatchedTerm(splitList(config.getBlackJobs()), cardText);
        if (jobTerm != null) {
            return FilterResult.reject("岗位黑名单命中（关键词：" + jobTerm + "）");
        }
        return FilterResult.pass();
    }

    static List<String> splitList(String raw) {
        if (raw == null) return Collections.emptyList();
        String s = raw.trim();
        if (s.isEmpty()) return Collections.emptyList();
        if (s.startsWith("[") && s.endsWith("]")) {
            s = s.substring(1, s.length() - 1);
        }
        if (s.trim().isEmpty()) return Collections.emptyList();
        List<String> result = new ArrayList<>();
        for (String part : s.split("[,，;；\\n\\r、]")) {
            String t = part.trim();
            // 去掉可能存在的成对引号
            t = t.replaceAll("^[\"']|[\"']$", "").trim();
            if (!t.isEmpty()) {
                result.add(t);
            }
        }
        return result;
    }

    /**
     * 解析通用筛选值列表：过滤空值与「不限」类占位值。
     */
    static List<String> resolveFilterValues(String raw) {
        List<String> result = new ArrayList<>();
        for (String item : splitList(raw)) {
            String norm = normalizeMatch(item);
            if (norm.isEmpty() || norm.equals("0") || norm.equals("不限") || norm.contains("不限")) {
                continue;
            }
            result.add(item);
        }
        return result;
    }

    /**
     * 在文本中查找命中的黑名单词条（去空格 + 大小写不敏感包含匹配），返回原始词条。
     */
    static String findMatchedTerm(Collection<String> patterns, String... texts) {
        if (patterns == null || patterns.isEmpty() || texts == null) return null;
        for (String p : patterns) {
            String np = normalizeMatch(p);
            if (np.isEmpty()) continue;
            for (String t : texts) {
                String nt = normalizeMatch(t);
                if (!nt.isEmpty() && nt.contains(np)) {
                    return p.trim();
                }
            }
        }
        return null;
    }

    // ==================== 工作经验 ====================

    /**
     * 判断经验文本是否为「不限/无需经验」等不限制经验的描述。
     * 空值同样视为不限（岗位未填写经验要求时不拦截）。
     */
    static boolean isExperienceUnlimited(String raw) {
        if (raw == null) return true;
        String s = normalizeMatch(raw)
                .replace('－', '-')
                .replace('～', '~')
                .replace('—', '-');
        if (s.isEmpty()) return true;
        return s.equals("0")
                || s.contains("不限")
                || s.contains("无需经验")
                || s.contains("无经验")
                || s.contains("不要求")
                || s.contains("无要求");
    }

    /**
     * 将经验要求文本解析为半开区间 [min, max)，max 可为正无穷。
     * 规则：
     * 在校/应届/实习 -> 点区间 [0,0]（交集判断时按 [0,0.5) 处理）；
     * 1年以内 -> [0,1)；a-b年 -> [a,b)；N年以上 -> [N,+∞)；无法解析返回 null（放行）。
     */
    static double[] parseExperienceRange(String raw) {
        if (isExperienceUnlimited(raw)) return null;
        String s = normalizeMatch(raw)
                .replace('－', '-')
                .replace('～', '~')
                .replace('—', '-');
        if (s.isEmpty()) return null;

        // 在校 / 应届 / 实习：视为 0 年经验点区间
        if (s.contains("在校") || s.contains("应届") || s.contains("实习")) {
            return new double[]{0, 0};
        }
        // N年以内 / N年以下 / N年内 -> [0, N]
        Matcher within = Pattern.compile("(\\d+(?:\\.\\d+)?)年?(?:以内|以下|内)").matcher(s);
        if (within.find()) {
            double n = parseDoubleSafe(within.group(1), 1);
            return new double[]{0, n};
        }
        // a-b年 / a至b年 / a到b年 -> [a, b) 半开区间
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
        // N年以上 / N年及以上 / N年起 -> [N, +∞)
        Matcher above = Pattern.compile("(\\d+(?:\\.\\d+)?)年?(?:及以上|以上|起)").matcher(s);
        if (above.find()) {
            double n = parseDoubleSafe(above.group(1), 0);
            return new double[]{n, Double.POSITIVE_INFINITY};
        }
        // 仅有单个数字（如「3年」）时按 [N, N+1) 处理
        Matcher single = Pattern.compile("(\\d+(?:\\.\\d+)?)").matcher(s);
        if (single.find()) {
            double n = parseDoubleSafe(single.group(1), 0);
            return new double[]{n, n + 1};
        }
        return null;
    }

    /**
     * 解析配置中用户勾选的多个经验项为区间列表；空或仅「不限」时返回空列表（不限制）。
     */
    static List<double[]> resolveExperienceRanges(String raw) {
        List<double[]> ranges = new ArrayList<>();
        for (String item : splitList(raw)) {
            if (isExperienceUnlimited(item)) {
                continue;
            }
            double[] range = parseExperienceRange(item);
            if (range != null) {
                ranges.add(range);
            }
        }
        return ranges;
    }

    /**
     * 判断两个经验区间是否存在交集（半开区间语义）。
     * 边界处理：用户选「1-3年」「3-5年」时，岗位「5年以上」下限 5 不在 [3,5) 内，故拦截；
     * 岗位「2年以上」「2-10年」「3-6年」与用户区间有交集，故放行。
     */
    static boolean experienceRangesOverlap(double[] a, double[] b) {
        if (a == null || b == null) return false;
        double aLo = a[0];
        double aHi = a[1];
        double bLo = b[0];
        double bHi = b[1];
        // 点区间 [0,0]（在校/应届/实习）扩展为 [0,0.5)，使其能与自身及 [0,1) 相交，但不与 [1,...) 相交
        if (aHi <= aLo) {
            aHi = aLo + 0.5;
        }
        if (bHi <= bLo) {
            bHi = bLo + 0.5;
        }
        return Math.max(aLo, bLo) < Math.min(aHi, bHi);
    }

    private static double parseDoubleSafe(String text, double fallback) {
        try {
            return Double.parseDouble(text);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    // ==================== 学历要求 ====================

    /**
     * 判断学历文本是否为「不限/不要求」等不限制学历的描述。
     * 空值同样视为不限（岗位未填写学历要求时不拦截）。
     */
    static boolean isDegreeUnlimited(String raw) {
        if (raw == null) return true;
        String s = normalizeMatch(raw);
        if (s.isEmpty()) return true;
        return s.equals("0")
                || s.contains("不限")
                || s.contains("不要求")
                || s.contains("无要求");
    }

    /**
     * 解析学历文本为规范等级名称集合。
     * 兼容：学历不限、统招本科、本科及以上、硕士、博士、大专/专科、高中、中专等写法。
     */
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

    /**
     * 将学历名称映射为可比较的等级数值：初中1 < 高中/中专2 < 大专3 < 本科4 < 硕士5 < 博士6。
     */
    static int degreeLevel(String code) {
        if (code == null) return 0;
        switch (code) {
            case "初中":
                return 1;
            case "高中":
            case "中专":
                return 2;
            case "大专":
                return 3;
            case "本科":
                return 4;
            case "硕士":
                return 5;
            case "博士":
                return 6;
            default:
                return 0;
        }
    }

    /**
     * 解析配置中的学历要求为允许的等级集合；空或仅「不限」时返回空集合（不限制）。
     */
    static Set<Integer> resolveDegreeLevels(String raw) {
        Set<Integer> allowed = new LinkedHashSet<>();
        for (String item : splitList(raw)) {
            if (isDegreeUnlimited(item)) {
                continue;
            }
            for (String code : parseDegreeCodes(item)) {
                if ("不限".equals(code)) continue;
                int level = degreeLevel(code);
                if (level > 0) {
                    allowed.add(level);
                }
            }
        }
        return allowed;
    }

    // ==================== 公司规模 ====================

    /**
     * 解析公司规模文本为人数区间 [min, max]。
     * 支持「0-20人」「20-99人」「100-499人」「10000人以上」「少于50人」等写法。
     * 无法解析或为「不限」时返回 null。
     */
    static double[] parseScaleRange(String raw) {
        if (raw == null) return null;
        String s = normalizeMatch(raw).replace("名", "").replace("人", "");
        if (s.isEmpty() || s.contains("不限")) return null;
        s = s.replace('－', '-').replace('～', '~').replace('—', '-');

        List<Double> nums = extractNumbers(s);
        if (nums.isEmpty()) return null;
        double first = nums.get(0);
        if (s.contains("以上") || s.contains("起")) {
            return new double[]{first, Double.POSITIVE_INFINITY};
        }
        if (s.contains("以下") || s.contains("以内") || s.contains("少于") || s.contains("小于")) {
            return new double[]{0, first};
        }
        if (nums.size() >= 2) {
            double lo = Math.min(first, nums.get(1));
            double hi = Math.max(first, nums.get(1));
            return new double[]{lo, hi};
        }
        return new double[]{first, first};
    }

    /**
     * 判断配置规模与岗位规模是否匹配：优先按人数区间交集判断，解析失败时退化为文本包含匹配。
     */
    private static boolean matchScale(String configured, String jobScale, double[] jobRange) {
        if (jobScale == null || jobScale.trim().isEmpty()) return false;
        double[] cfgRange = parseScaleRange(configured);
        if (cfgRange != null && jobRange != null) {
            return jobRange[1] >= cfgRange[0] && jobRange[0] <= cfgRange[1];
        }
        String want = normalizeMatch(configured);
        String have = normalizeMatch(jobScale);
        return !want.isEmpty() && !have.isEmpty() && (have.contains(want) || want.contains(have));
    }

    // ==================== 薪资区间 ====================

    /**
     * 解析薪资文本为 K/月 区间 [minK, maxK]。
     * 支持：15-25k·14薪、10-20k、200-300元/天（按 21.75 天折算）、3000-5000元/月、
     * 30-50万/年（折算月薪）、面议/无法解析返回 null。
     */
    static double[] parseSalaryRange(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || s.contains("面议")) return null;
        s = s.replaceAll("\\s+", "")
                .replace('－', '-')
                .replace('～', '~')
                .replace('—', '-');

        boolean perDay = s.contains("元/天") || s.contains("/天");
        boolean perMonthYuan = s.contains("元/月") || s.contains("/月");
        boolean perYear = s.contains("万/年") || s.contains("/年") || s.contains("年薪");
        boolean hasWan = s.contains("万");
        boolean hasK = s.toLowerCase(Locale.ROOT).contains("k");

        List<Double> nums = extractNumbers(s);
        if (nums.isEmpty()) return null;
        double min = nums.get(0);
        double max = nums.size() >= 2 ? nums.get(1) : min;
        if (min > max) {
            double t = min;
            min = max;
            max = t;
        }
        // 处理「15k以上」「15k以下」这类单边描述
        if (nums.size() == 1) {
            if (s.contains("以上") || s.contains("起")) {
                max = Double.POSITIVE_INFINITY;
            } else if (s.contains("以下") || s.contains("以内")) {
                min = 0;
            }
        }

        if (perDay) {
            // 按每月 21.75 个工作日折算为 K/月
            return new double[]{min * 21.75 / 1000.0, max * 21.75 / 1000.0};
        }
        if (perYear && hasWan) {
            // 万元/年 -> K/月
            return new double[]{min * 10.0 / 12.0, max * 10.0 / 12.0};
        }
        if (perYear) {
            return new double[]{min / 12.0 / 1000.0, max / 12.0 / 1000.0};
        }
        if (perMonthYuan) {
            return new double[]{min / 1000.0, max / 1000.0};
        }
        if (hasK) {
            return new double[]{min, max};
        }
        if (hasWan) {
            // 未标注单位但带“万”，按年薪折算为月薪 K
            return new double[]{min * 10.0 / 12.0, max * 10.0 / 12.0};
        }
        // 无单位：数值较大时按 元/月 处理，否则按 K/月 处理
        if (max > 200) {
            return new double[]{min / 1000.0, max / 1000.0};
        }
        return new double[]{min, max};
    }

    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\d+(?:\\.\\d+)?");

    /**
     * 提取文本中的前两个数字（用于薪资/规模区间解析）。
     */
    private static List<Double> extractNumbers(String text) {
        List<Double> nums = new ArrayList<>();
        Matcher m = NUMBER_PATTERN.matcher(text);
        while (m.find() && nums.size() < 2) {
            try {
                nums.add(Double.parseDouble(m.group()));
            } catch (NumberFormatException ignored) {
            }
        }
        return nums;
    }
}
