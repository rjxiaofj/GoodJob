// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.boss;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Boss 岗位统一过滤器：黑名单（公司/职位/招聘者）、HR 活跃状态、薪资、经验。
 * <p>
 * 主流程投递拦截与详情入库标记共用同一套判定，保证两边结论一致。
 */
public final class BossJobFilter {

    public static final String CATEGORY_JOB_BLACKLIST = "职位黑名单";
    public static final String CATEGORY_COMPANY_BLACKLIST = "公司黑名单";
    public static final String CATEGORY_RECRUITER_BLACKLIST = "招聘者黑名单";
    public static final String CATEGORY_HR_INACTIVE = "HR活跃状态";
    public static final String CATEGORY_SALARY = "薪资不符";
    public static final String CATEGORY_EXPERIENCE = "经验不符";
    public static final String CATEGORY_CITY = "城市不符";

    private static final String UNLIMITED = "0";

    /** 薪资区间（单位 K/月），maxK 为 Double.POSITIVE_INFINITY 表示不封顶 */
    public record SalaryRange(double minK, double maxK) {
        public boolean overlaps(double jobMin, double jobMax) {
            return jobMax >= minK && jobMin <= maxK;
        }
    }

    public record FilterResult(boolean filtered, String category, String reason, String matchedTerm) {
        public static FilterResult pass() {
            return new FilterResult(false, null, "", null);
        }

        public static FilterResult reject(String category, String reason, String matchedTerm) {
            return new FilterResult(true, category, reason, matchedTerm);
        }
    }

    private static final Map<String, SalaryRange> SALARY_RANGES = new HashMap<>();
    private static final Map<String, String> SALARY_NAME_TO_CODE = new HashMap<>();
    private static final Map<String, String> EXPERIENCE_NAME_TO_CODE = new HashMap<>();

    static {
        // Boss 薪资字典
        SALARY_RANGES.put("402", new SalaryRange(0, 3));
        SALARY_RANGES.put("403", new SalaryRange(3, 5));
        SALARY_RANGES.put("404", new SalaryRange(5, 10));
        SALARY_RANGES.put("405", new SalaryRange(10, 20));
        SALARY_RANGES.put("406", new SalaryRange(20, 50));
        SALARY_RANGES.put("407", new SalaryRange(50, Double.POSITIVE_INFINITY));

        SALARY_NAME_TO_CODE.put("3k以下", "402");
        SALARY_NAME_TO_CODE.put("3-5k", "403");
        SALARY_NAME_TO_CODE.put("5-10k", "404");
        SALARY_NAME_TO_CODE.put("10-20k", "405");
        SALARY_NAME_TO_CODE.put("20-50k", "406");
        SALARY_NAME_TO_CODE.put("50k以上", "407");
        SALARY_NAME_TO_CODE.put("不限", UNLIMITED);

        EXPERIENCE_NAME_TO_CODE.put("在校生", "108");
        EXPERIENCE_NAME_TO_CODE.put("应届毕业生", "102");
        EXPERIENCE_NAME_TO_CODE.put("应届生", "102");
        EXPERIENCE_NAME_TO_CODE.put("在校/应届", "102"); // 另见 parseExperienceCodes：同时命中 108/102
        EXPERIENCE_NAME_TO_CODE.put("经验不限", "101");
        EXPERIENCE_NAME_TO_CODE.put("1年以下", "103");
        EXPERIENCE_NAME_TO_CODE.put("1年以内", "103");
        EXPERIENCE_NAME_TO_CODE.put("1-3年", "104");
        EXPERIENCE_NAME_TO_CODE.put("3-5年", "105");
        EXPERIENCE_NAME_TO_CODE.put("5-10年", "106");
        EXPERIENCE_NAME_TO_CODE.put("10年以上", "107");
        EXPERIENCE_NAME_TO_CODE.put("不限", UNLIMITED);
    }

    private BossJobFilter() {
    }

    // ==================== 文本归一化与匹配 ====================

    /** 去首尾空白并转小写（Locale.ROOT） */
    public static String normalize(String text) {
        if (text == null) return "";
        return text.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeName(String text) {
        if (text == null) return "";
        return text.trim().toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", "")
                .replace('－', '-')
                .replace('～', '~');
    }

    /** 返回命中的黑名单词条（原始词条，去首尾空白），未命中返回 null */
    public static String findMatchedTerm(Collection<String> patterns, String... texts) {
        if (patterns == null || patterns.isEmpty() || texts == null) return null;
        for (String p : patterns) {
            String np = normalize(p);
            if (np.isEmpty()) continue;
            for (String t : texts) {
                String nt = normalize(t);
                if (!nt.isEmpty() && nt.contains(np)) {
                    return p.trim();
                }
            }
        }
        return null;
    }

    public static String findMatchedTerm(Collection<String> patterns, Collection<String> texts) {
        if (texts == null) return null;
        return findMatchedTerm(patterns, texts.toArray(new String[0]));
    }

    public static boolean matchesBlacklist(Collection<String> patterns, String... texts) {
        return findMatchedTerm(patterns, texts) != null;
    }

    // ==================== 字典映射 ====================

    /**
     * 按类型把选项名称/代码转换为 Boss code。
     * 支持 salary 与 experience；其他类型返回 null。
     */
    public static String codeForName(String type, String raw) {
        if (raw == null) return null;
        String s = normalizeName(raw);
        if (s.isEmpty()) return null;
        if ("salary".equals(type)) {
            if (UNLIMITED.equals(s)) return UNLIMITED;
            if (SALARY_RANGES.containsKey(s)) return s;
            return SALARY_NAME_TO_CODE.get(s);
        }
        if ("experience".equals(type)) {
            if (UNLIMITED.equals(s)) return UNLIMITED;
            if (s.equals("不限")) return UNLIMITED;
            if (EXPERIENCE_CODES.contains(s)) return s;
            return EXPERIENCE_NAME_TO_CODE.get(s);
        }
        return null;
    }

    private static final Set<String> EXPERIENCE_CODES = Set.of(
            "101", "102", "103", "104", "105", "106", "107", "108");

    // ==================== 薪资 ====================

    /**
     * 将用户配置的薪资列表解析为区间集合；返回空集合表示不限制。
     * 同时支持 code（"404"）与名称（"5-10K"）；混有 "0"/"不限" 时忽略 "0"，以具体选项为准。
     */
    public static List<SalaryRange> resolveSalaryRanges(Collection<String> configured) {
        if (configured == null || configured.isEmpty()) return Collections.emptyList();
        Set<String> codes = new LinkedHashSet<>();
        for (String raw : configured) {
            String code = codeForName("salary", raw);
            if (code != null) codes.add(code);
        }
        codes.remove(UNLIMITED);
        List<SalaryRange> ranges = new ArrayList<>();
        for (String code : codes) {
            SalaryRange r = SALARY_RANGES.get(code);
            if (r != null) ranges.add(r);
        }
        return ranges;
    }

    /** 兼容加密字体字符解码 */
    public static String decodeSalaryText(String text) {
        if (text == null) return "";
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

    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\d+(?:\\.\\d+)?");

    private static double[] extractNumbers(String text) {
        Matcher m = NUMBER_PATTERN.matcher(text);
        List<Double> nums = new ArrayList<>();
        while (m.find() && nums.size() < 2) {
            try {
                nums.add(Double.parseDouble(m.group()));
            } catch (NumberFormatException ignore) {
            }
        }
        if (nums.isEmpty()) return null;
        double min = nums.get(0);
        double max = nums.size() > 1 ? nums.get(1) : min;
        if (min > max) {
            double t = min;
            min = max;
            max = t;
        }
        return new double[]{min, max};
    }

    /**
     * 解析岗位薪资描述，返回 K/月 区间；面议或无法解析返回 null。
     * 支持：15-25K、15-25K·14薪、20K、150-200元/天、3000-5000元/月、加密字体文本。
     */
    public static SalaryRange parseSalaryRange(String raw) {
        if (raw == null) return null;
        String s = decodeSalaryText(raw).trim();
        if (s.isEmpty() || s.contains("面议")) return null;
        s = s.replaceAll("\\s+", "")
                .replace('－', '-')
                .replace('～', '~');
        // 去掉 ·14薪 / .13薪 等后缀
        s = s.replaceAll("[·.]?\\d+薪$", "");

        boolean perDay = s.contains("元/天") || s.contains("/天");
        boolean perMonthYuan = s.contains("元/月");
        boolean hasK = s.toLowerCase(Locale.ROOT).contains("k");

        double[] nums = extractNumbers(s);
        if (nums == null) return null;
        double min = nums[0];
        double max = nums[1];

        if (perDay) {
            // 按 21.75 天折算月薪（K）
            return new SalaryRange(min * 21.75 / 1000.0, max * 21.75 / 1000.0);
        }
        if (perMonthYuan) {
            return new SalaryRange(min / 1000.0, max / 1000.0);
        }
        if (hasK) {
            return new SalaryRange(min, max);
        }
        // 无单位：数值较大时按 元/月 处理，否则按 K 处理
        if (max > 200) {
            return new SalaryRange(min / 1000.0, max / 1000.0);
        }
        return new SalaryRange(min, max);
    }

    /**
     * 岗位薪资是否满足配置要求。配置为不限/空时始终通过。
     */
    public static boolean isSalaryAccepted(String salaryDesc, Collection<String> configured) {
        List<SalaryRange> ranges = resolveSalaryRanges(configured);
        if (ranges.isEmpty()) return true;
        SalaryRange job = parseSalaryRange(salaryDesc);
        if (job == null) return false;
        for (SalaryRange r : ranges) {
            if (r.overlaps(job.minK(), job.maxK())) return true;
        }
        return false;
    }

    // ==================== 经验 ====================

    /**
     * 解析经验文本为 Boss 经验 code 集合。
     * 兼容 code、名称以及页面常见写法差异（在校/应届、1年以内、应届生、经验不限等）。
     */
    public static Set<String> parseExperienceCodes(String raw) {
        Set<String> result = new LinkedHashSet<>();
        if (raw == null) return result;
        String s = normalizeName(raw);
        if (s.isEmpty()) return result;
        if (EXPERIENCE_CODES.contains(s)) {
            result.add(s);
            return result;
        }
        if (UNLIMITED.equals(s) || s.equals("不限")) {
            result.add("101");
            return result;
        }
        boolean zaiXiao = s.contains("在校");
        boolean yingJie = s.contains("应届");
        if (zaiXiao) result.add("108");
        if (yingJie) result.add("102");
        if (zaiXiao || yingJie) return result;

        if (s.contains("经验不限")) {
            result.add("101");
            return result;
        }
        if (s.contains("1年以下") || s.contains("1年以内")
                || s.contains("一年以下") || s.contains("一年以内")) {
            result.add("103");
            return result;
        }
        if (s.contains("10年以上") || s.contains("十年以上")) {
            result.add("107");
            return result;
        }
        Matcher m = Pattern.compile("(\\d+)[-~至到](\\d+)年").matcher(s);
        if (m.find()) {
            try {
                int lo = Integer.parseInt(m.group(1));
                int hi = Integer.parseInt(m.group(2));
                if (lo == 1 && hi == 3) result.add("104");
                else if (lo == 3 && hi == 5) result.add("105");
                else if (lo == 5 && hi == 10) result.add("106");
            } catch (NumberFormatException ignore) {
            }
            return result;
        }
        return result;
    }

    /** 判断文本是否是 Boss 可识别的经验要求（用于 DOM 兜底提取） */
    public static boolean isRecognizedExperience(String text) {
        return !parseExperienceCodes(text).isEmpty();
    }

    /**
     * 将用户配置的经验列表解析为允许的 code 集合；返回空集合表示不限制。
     * 混有 "0"/"不限" 与具体选项时忽略不限，以具体选项为准。
     */
    public static Set<String> resolveExperienceCodes(Collection<String> configured) {
        if (configured == null || configured.isEmpty()) return Collections.emptySet();
        Set<String> allowed = new LinkedHashSet<>();
        for (String raw : configured) {
            if (raw == null) continue;
            String norm = normalizeName(raw);
            if (norm.isEmpty() || UNLIMITED.equals(norm) || norm.equals("不限")) continue;
            allowed.addAll(parseExperienceCodes(raw));
        }
        return allowed;
    }

    /**
     * 岗位经验是否满足配置要求。配置为不限/空时始终通过。
     */
    public static boolean isExperienceAccepted(String experienceName, Collection<String> configured) {
        Set<String> allowed = resolveExperienceCodes(configured);
        if (allowed.isEmpty()) return true;
        Set<String> jobCodes = parseExperienceCodes(experienceName);
        if (jobCodes.isEmpty()) return false;
        for (String code : jobCodes) {
            if (allowed.contains(code)) return true;
        }
        return false;
    }

    // ==================== 统一过滤 ====================

    public static FilterResult filter(
            String jobName,
            String salary,
            String experience,
            Collection<String> companyNames,
            String hrName,
            String hrTitle,
            String hrActive,
            Collection<String> blackCompanies,
            Collection<String> blackRecruiters,
            Collection<String> blackJobs,
            Collection<String> configuredSalary,
            Collection<String> configuredExperience,
            boolean filterDeadHR) {
        return filter(jobName, salary, experience, companyNames, hrName, hrTitle, hrActive,
                blackCompanies, blackRecruiters, blackJobs, configuredSalary, configuredExperience,
                filterDeadHR, null, null);
    }

    /**
     * 带城市约束的统一过滤。Boss 搜索页在本地岗位不足时会混入其他城市的推荐岗位，
     * 必须在投递前按配置城市做本地兜底过滤。
     */
    public static FilterResult filter(
            String jobName,
            String salary,
            String experience,
            Collection<String> companyNames,
            String hrName,
            String hrTitle,
            String hrActive,
            Collection<String> blackCompanies,
            Collection<String> blackRecruiters,
            Collection<String> blackJobs,
            Collection<String> configuredSalary,
            Collection<String> configuredExperience,
            boolean filterDeadHR,
            Collection<String> allowedCities,
            String jobLocation) {

        String jobTerm = findMatchedTerm(blackJobs, jobName);
        if (jobTerm != null) {
            return FilterResult.reject(CATEGORY_JOB_BLACKLIST,
                    "职位黑名单命中（关键词：" + jobTerm + "）", jobTerm);
        }

        if (filterDeadHR && hrActive != null && hrActive.contains("年")) {
            return FilterResult.reject(CATEGORY_HR_INACTIVE,
                    "HR活跃状态为不活跃（" + hrActive + "）", hrActive);
        }

        String companyTerm = findMatchedTerm(blackCompanies, companyNames);
        if (companyTerm != null) {
            return FilterResult.reject(CATEGORY_COMPANY_BLACKLIST,
                    "公司黑名单命中（关键词：" + companyTerm + "）", companyTerm);
        }

        String recruiterTerm = findMatchedTerm(blackRecruiters, hrTitle, hrName);
        if (recruiterTerm != null) {
            return FilterResult.reject(CATEGORY_RECRUITER_BLACKLIST,
                    "招聘者黑名单命中（关键词：" + recruiterTerm + "）", recruiterTerm);
        }

        if (!isCityAccepted(jobLocation, allowedCities)) {
            return FilterResult.reject(CATEGORY_CITY,
                    "城市不符（岗位：" + (jobLocation == null ? "" : jobLocation) + "，要求："
                            + String.join("/", allowedCities == null ? List.of() : allowedCities) + "）",
                    jobLocation);
        }

        if (!isSalaryAccepted(salary, configuredSalary)) {
            return FilterResult.reject(CATEGORY_SALARY,
                    "薪资不符（岗位：" + (salary == null ? "" : salary) + "，要求："
                            + String.join("/", configuredSalary == null ? List.of() : configuredSalary) + "）",
                    salary);
        }

        if (!isExperienceAccepted(experience, configuredExperience)) {
            return FilterResult.reject(CATEGORY_EXPERIENCE,
                    "经验不符（岗位：" + (experience == null ? "" : experience) + "，要求："
                            + String.join("/", configuredExperience == null ? List.of() : configuredExperience) + "）",
                    experience);
        }

        return FilterResult.pass();
    }

    private static String normalizeCity(String city) {
        if (city == null) return "";
        String s = city.trim().replaceAll("\s+", "").toLowerCase(Locale.ROOT);
        if (s.endsWith("市")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /**
     * 岗位地点是否在配置城市内。配置为空/不限/全国时不做限制；
     * 岗位地点缺失时放行，避免因页面字段缺失误杀。
     */
    public static boolean isCityAccepted(String jobLocation, Collection<String> allowedCities) {
        if (allowedCities == null || allowedCities.isEmpty()) return true;
        String loc = normalizeCity(jobLocation);
        if (loc.isEmpty()) return true;
        for (String city : allowedCities) {
            String c = normalizeCity(city);
            if (c.isEmpty() || c.contains("全国") || c.equals("不限")) return true;
            if (loc.contains(c) || c.contains(loc)) return true;
        }
        return false;
    }

    /**
     * 从岗位详情 JSON 的 zpData 中提取所有可能的公司名称别名（brandName / comName 等）。
     */
    public static List<String> extractCompanyNames(JSONObject zpData) {
        List<String> names = new ArrayList<>();
        if (zpData == null) return names;
        JSONObject brand = zpData.optJSONObject("brandComInfo");
        JSONObject jobInfo = zpData.optJSONObject("jobInfo");
        if (brand != null) {
            addIfPresent(names, brand.optString("brandName", null));
            addIfPresent(names, brand.optString("comName", null));
            addIfPresent(names, brand.optString("companyName", null));
        }
        if (jobInfo != null) {
            addIfPresent(names, jobInfo.optString("brandName", null));
            addIfPresent(names, jobInfo.optString("companyName", null));
        }
        return names;
    }

    private static void addIfPresent(List<String> target, String value) {
        if (value == null) return;
        String trimmed = value.trim();
        if (!trimmed.isEmpty() && !target.contains(trimmed)) {
            target.add(trimmed);
        }
    }
}
