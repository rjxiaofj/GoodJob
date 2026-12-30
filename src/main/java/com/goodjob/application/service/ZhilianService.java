// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.application.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.goodjob.application.entity.ZhilianConfigEntity;
import com.goodjob.application.entity.ZhilianOptionEntity;
import com.goodjob.application.entity.ZhilianJobDataEntity;
import com.goodjob.application.mapper.ZhilianConfigMapper;
import com.goodjob.application.mapper.ZhilianOptionMapper;
import com.goodjob.application.mapper.ZhilianJobDataMapper;
import com.goodjob.worker.zhilian.ZhilianConfig;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@Slf4j
@RequiredArgsConstructor
public class ZhilianService {

    /** 内置智联主要城市编码表（与 zhilian_option 中的真实城市编码一致） */
    public static final Map<String, String> BUILTIN_CITY_CODES;
    static {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("全国", "0");
        m.put("不限", "0");
        m.put("北京", "530");
        m.put("上海", "538");
        m.put("天津", "531");
        m.put("重庆", "551");
        m.put("广州", "763");
        m.put("深圳", "765");
        m.put("佛山", "768");
        m.put("东莞", "779");
        m.put("武汉", "736");
        m.put("西安", "854");
        m.put("成都", "801");
        m.put("大连", "600");
        m.put("长春", "613");
        m.put("沈阳", "599");
        m.put("南京", "635");
        m.put("苏州", "639");
        m.put("无锡", "636");
        m.put("常州", "638");
        m.put("徐州", "637");
        m.put("杭州", "653");
        m.put("宁波", "654");
        m.put("温州", "655");
        m.put("合肥", "664");
        m.put("福州", "681");
        m.put("厦门", "682");
        m.put("济南", "702");
        m.put("青岛", "703");
        m.put("郑州", "719");
        m.put("洛阳", "721");
        m.put("长沙", "749");
        m.put("哈尔滨", "622");
        m.put("石家庄", "565");
        m.put("太原", "576");
        m.put("昆明", "831");
        m.put("南昌", "691");
        m.put("贵阳", "822");
        m.put("兰州", "864");
        m.put("乌鲁木齐", "890");
        m.put("南宁", "785");
        m.put("呼和浩特", "587");
        m.put("香港", "561");
        BUILTIN_CITY_CODES = Collections.unmodifiableMap(m);
    }

    public static String normalizeCityName(String city) {
        if (city == null) return "";
        String s = city.trim();
        if (s.length() > 1 && s.endsWith("市")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        return s;
    }

    public static String getBuiltinCityCode(String city) {
        String normalized = normalizeCityName(city);
        if (normalized.isEmpty()) return null;
        return BUILTIN_CITY_CODES.get(normalized);
    }

    private final ZhilianConfigMapper zhilianConfigMapper;
    private final ZhilianOptionMapper zhilianOptionMapper;
    private final ZhilianJobDataMapper zhilianJobDataMapper;
    private final DataSource dataSource;

    /** 获取第一条配置（通常只有一条） */
    public ZhilianConfigEntity getFirstConfig() {
        QueryWrapper<ZhilianConfigEntity> wrapper = new QueryWrapper<>();
        wrapper.orderByAsc("id");
        wrapper.last("LIMIT 1");
        return zhilianConfigMapper.selectOne(wrapper);
    }

    /** 从专表构建 ZhilianConfig */
    public ZhilianConfig loadZhilianConfig() {
        ZhilianConfigEntity entity = getFirstConfig();
        ZhilianConfig config = new ZhilianConfig();
        if (entity == null) {
            log.warn("zhilian_config 表为空，使用默认空配置");
            config.setKeywords(new ArrayList<>());
            config.setCityCode("0");
            config.setCityName("");
            config.setSalary("0");
            config.setEnableAI(false);
            return config;
        }

        config.setKeywords(parseListString(entity.getKeywords()));

        String rawCity = safeTrim(entity.getCityCode());
        String cityCode = resolveCityCode(rawCity);
        String cityName = resolveCityName(rawCity, cityCode);
        config.setCityCode(cityCode);
        config.setCityName(cityName);

        String salary = safeTrim(entity.getSalary());
        config.setSalary(salary == null || salary.isEmpty() || "不限".equals(salary) ? "0" : salary);

        config.setExperience(entity.getExperience());
        config.setDegree(entity.getDegree());
        config.setIndustry(entity.getIndustry());
        config.setScale(entity.getScale());
        config.setExpectedSalary(entity.getExpectedSalary());
        config.setBlackCompanies(entity.getBlackCompanies());
        config.setBlackRecruiters(entity.getBlackRecruiters());
        config.setBlackJobs(entity.getBlackJobs());
        config.setSayHi(entity.getSayHi());
        config.setEnableAI(Boolean.TRUE.equals(entity.getEnableAI()));
        return config;
    }

    /** 城市编码解析顺序：数据库选项 -> 内置编码表 -> 纯数字编码 -> 回退 0 */
    public String resolveCityCode(String rawCity) {
        String city = safeTrim(rawCity);
        if (city == null || city.isEmpty()) return "0";
        String normalized = normalizeCityName(city);
        if (normalized.isEmpty() || "不限".equals(normalized) || "全国".equals(normalized) || "0".equals(normalized)) {
            return "0";
        }
        String dbCode = null;
        try {
            dbCode = getCodeByTypeAndName("city", city);
            if (dbCode == null || dbCode.isBlank()) {
                dbCode = getCodeByTypeAndName("city", normalized);
            }
        } catch (Exception e) {
            log.debug("查询 zhilian_option 城市编码失败，使用内置表兜底: {}", e.getMessage());
        }
        if (dbCode != null && !dbCode.isBlank()) return dbCode.trim();
        String builtin = getBuiltinCityCode(normalized);
        if (builtin != null) return builtin;
        if (city.chars().allMatch(Character::isDigit)) return city;
        log.warn("智联配置中的城市 {} 未找到编码，回退为 0，并保留城市名做本地过滤", city);
        return "0";
    }

    private String resolveCityName(String rawCity, String cityCode) {
        String city = safeTrim(rawCity);
        if (city == null || city.isEmpty()) return "";
        if (city.chars().allMatch(Character::isDigit)) {
            try {
                String name = getNameByTypeAndCode("city", city);
                if (name != null && !name.isBlank()) return normalizeCityName(name);
            } catch (Exception ignored) {}
            for (Map.Entry<String, String> en : BUILTIN_CITY_CODES.entrySet()) {
                if (en.getValue().equals(city) && !"0".equals(city)) return en.getKey();
            }
            return "";
        }
        String normalized = normalizeCityName(city);
        if ("不限".equals(normalized) || "全国".equals(normalized) || "0".equals(normalized)) return "";
        return normalized;
    }

    /** 根据城市编码获取中文名（供 Worker 本地城市过滤使用） */
    public String resolveCityNameByCode(String cityCode) {
        if (cityCode == null || cityCode.isBlank() || "0".equals(cityCode.trim())) return "";
        String code = cityCode.trim();
        try {
            String name = getNameByTypeAndCode("city", code);
            if (name != null && !name.isBlank()) return normalizeCityName(name);
        } catch (Exception ignored) {}
        for (Map.Entry<String, String> en : BUILTIN_CITY_CODES.entrySet()) {
            if (en.getValue().equals(code)) return en.getKey();
        }
        return "";
    }

    public List<String> parseListString(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new ArrayList<>();
        String s = raw.trim().replace('，', ',');
        if (s.startsWith("[") && s.endsWith("]")) s = s.substring(1, s.length() - 1);
        if (s.trim().isEmpty()) return new ArrayList<>();
        return java.util.Arrays.stream(s.split(","))
                .map(String::trim)
                .map(this::stripWrapperQuotes)
                .filter(str -> !str.isEmpty())
                .collect(Collectors.toList());
    }

    private String safeTrim(String s) { return s == null ? null : s.trim(); }

    private String stripWrapperQuotes(String value) {
        if (value == null || value.length() < 2) return value;
        char first = value.charAt(0);
        char last = value.charAt(value.length() - 1);
        if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
            return value.substring(1, value.length() - 1).trim();
        }
        return value;
    }

    /**
     * 选择性更新：若传入 ID 则按 ID 更新；否则更新第一条记录（不存在则插入）
     */
    public ZhilianConfigEntity updateConfig(ZhilianConfigEntity config) {
        if (config == null) return null;
        if (config.getId() != null) {
            config.setUpdatedAt(LocalDateTime.now());
            zhilianConfigMapper.updateById(config);
            return zhilianConfigMapper.selectById(config.getId());
        }
        return saveOrUpdateFirstSelective(config);
    }

    /**
     * 保存或选择性更新第一条记录（仅覆盖非 null 字段；空字符串会正常写入用于清空文本配置）
     */
    public ZhilianConfigEntity saveOrUpdateFirstSelective(ZhilianConfigEntity incoming) {
        if (incoming == null) return null;
        ZhilianConfigEntity first = getFirstConfig();
        LocalDateTime now = LocalDateTime.now();
        if (first == null) {
            incoming.setId(null);
            if (incoming.getCreatedAt() == null) incoming.setCreatedAt(now);
            incoming.setUpdatedAt(now);
            zhilianConfigMapper.insert(incoming);
            ZhilianConfigEntity reloaded = getFirstConfig();
            return reloaded != null ? reloaded : incoming;
        }
        mergeNonNullConfigFields(first, incoming);
        first.setUpdatedAt(now);
        zhilianConfigMapper.updateById(first);
        return first;
    }

    private void mergeNonNullConfigFields(ZhilianConfigEntity target, ZhilianConfigEntity source) {
        if (source.getKeywords() != null) target.setKeywords(source.getKeywords());
        if (source.getCityCode() != null) target.setCityCode(source.getCityCode());
        if (source.getSalary() != null) target.setSalary(source.getSalary());
        if (source.getExperience() != null) target.setExperience(source.getExperience());
        if (source.getDegree() != null) target.setDegree(source.getDegree());
        if (source.getIndustry() != null) target.setIndustry(source.getIndustry());
        if (source.getScale() != null) target.setScale(source.getScale());
        if (source.getExpectedSalary() != null) target.setExpectedSalary(source.getExpectedSalary());
        if (source.getBlackCompanies() != null) target.setBlackCompanies(source.getBlackCompanies());
        if (source.getBlackRecruiters() != null) target.setBlackRecruiters(source.getBlackRecruiters());
        if (source.getBlackJobs() != null) target.setBlackJobs(source.getBlackJobs());
        if (source.getSayHi() != null) target.setSayHi(source.getSayHi());
        if (source.getEnableAI() != null) target.setEnableAI(source.getEnableAI());
    }

    // ========== Option 辅助 ==========

    public List<ZhilianOptionEntity> getOptionsByType(String type) {
        return zhilianOptionMapper.selectList(
                new QueryWrapper<ZhilianOptionEntity>()
                        .eq("type", type)
                        .orderByAsc("sort_order")
        );
    }

    public ZhilianOptionEntity getOptionByTypeAndCode(String type, String code) {
        return zhilianOptionMapper.selectOne(
                new QueryWrapper<ZhilianOptionEntity>()
                        .eq("type", type)
                        .eq("code", code)
                        .last("LIMIT 1")
        );
    }

    public String getCodeByTypeAndName(String type, String name) {
        ZhilianOptionEntity e = zhilianOptionMapper.selectOne(
                new QueryWrapper<ZhilianOptionEntity>()
                        .eq("type", type)
                        .eq("name", name)
                        .last("LIMIT 1")
        );
        return e == null ? null : e.getCode();
    }

    public String getNameByTypeAndCode(String type, String code) {
        ZhilianOptionEntity e = getOptionByTypeAndCode(type, code);
        return e == null ? null : e.getName();
    }

    // ==================== 数据表初始化与数据操作 ====================

    @PostConstruct
    public void ensureZhilianDataTableExists() {
        if (dataSource == null) return;
        String createDataSql = "CREATE TABLE IF NOT EXISTS zhilian_data (" +
                " id INTEGER PRIMARY KEY AUTOINCREMENT," +
                " job_id VARCHAR(64)," +
                " job_title VARCHAR(200)," +
                " job_link VARCHAR(300)," +
                " salary VARCHAR(100)," +
                " location VARCHAR(100)," +
                " experience VARCHAR(100)," +
                " degree VARCHAR(100)," +
                " company_name VARCHAR(200)," +
                " industry VARCHAR(100)," +
                " company_scale VARCHAR(100)," +
                " hr_name VARCHAR(100)," +
                " hr_title VARCHAR(100)," +
                " delivery_status VARCHAR(20) DEFAULT '未投递'," +
                " create_time DATETIME," +
                " update_time DATETIME" +
                ")";
        String createConfigSql = "CREATE TABLE IF NOT EXISTS zhilian_config (" +
                " id INTEGER PRIMARY KEY AUTOINCREMENT," +
                " keywords TEXT," +
                " city_code VARCHAR(200)," +
                " salary VARCHAR(50)," +
                " experience TEXT," +
                " degree TEXT," +
                " industry TEXT," +
                " scale TEXT," +
                " expected_salary TEXT," +
                " black_companies TEXT," +
                " black_recruiters TEXT," +
                " black_jobs TEXT," +
                " say_hi TEXT," +
                " enable_ai INTEGER DEFAULT 0," +
                " created_at DATETIME DEFAULT CURRENT_TIMESTAMP," +
                " updated_at DATETIME DEFAULT CURRENT_TIMESTAMP" +
                ")";
        String createOptionSql = "CREATE TABLE IF NOT EXISTS zhilian_option (" +
                " id INTEGER PRIMARY KEY AUTOINCREMENT," +
                " type VARCHAR(50)," +
                " name VARCHAR(100)," +
                " code VARCHAR(100)," +
                " sort_order INTEGER," +
                " created_at DATETIME," +
                " updated_at DATETIME" +
                ")";
        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute(createConfigSql);
            stmt.execute(createDataSql);
            stmt.execute(createOptionSql);

            // 兼容旧库：逐列补齐 zhilian_config 字段，已存在则忽略异常
            String[] configTextColumns = {
                    "experience", "degree", "industry", "scale", "expected_salary",
                    "black_companies", "black_recruiters", "black_jobs", "say_hi"
            };
            for (String column : configTextColumns) {
                try {
                    stmt.execute("ALTER TABLE zhilian_config ADD COLUMN " + column + " TEXT");
                } catch (Exception ignored) {}
            }
            try {
                stmt.execute("ALTER TABLE zhilian_config ADD COLUMN enable_ai INTEGER DEFAULT 0");
            } catch (Exception ignored) {}

            // 兼容旧库：逐列补齐 zhilian_data 采集字段
            String[] dataTextColumns = {"industry", "company_scale", "hr_name", "hr_title"};
            for (String column : dataTextColumns) {
                try {
                    stmt.execute("ALTER TABLE zhilian_data ADD COLUMN " + column + " TEXT");
                } catch (Exception ignored) {}
            }

            seedCityOptions(conn);
            log.info("确保智联数据表、配置表扩展字段与城市选项已就绪");
        } catch (Exception e) {
            log.warn("初始化智联数据表失败: {}", e.getMessage());
        }
    }

    /** 仅补全缺失的内置城市选项，不覆盖已有记录 */
    public void seedCityOptions(Connection conn) {
        if (conn == null) return;
        String checkSql = "SELECT COUNT(*) FROM zhilian_option WHERE type = 'city' AND (name = ? OR code = ?)";
        String insertSql = "INSERT INTO zhilian_option (type, name, code, sort_order, created_at, updated_at) " +
                "VALUES ('city', ?, ?, ?, ?, ?)";
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        int inserted = 0;
        try (PreparedStatement checkPs = conn.prepareStatement(checkSql);
             PreparedStatement insertPs = conn.prepareStatement(insertSql)) {
            int sort = 0;
            for (Map.Entry<String, String> entry : BUILTIN_CITY_CODES.entrySet()) {
                sort++;
                String name = entry.getKey();
                String code = entry.getValue();
                if ("不限".equals(name)) continue; // 数据库已有「不限」=0 时不重复插同名占位
                checkPs.setString(1, name);
                checkPs.setString(2, code);
                try (ResultSet rs = checkPs.executeQuery()) {
                    if (rs.next() && rs.getInt(1) > 0) continue;
                }
                insertPs.setString(1, name);
                insertPs.setString(2, code);
                insertPs.setInt(3, sort);
                insertPs.setTimestamp(4, now);
                insertPs.setTimestamp(5, now);
                insertPs.executeUpdate();
                inserted++;
            }
            if (inserted > 0) {
                log.info("已补全智联城市编码选项 {} 条", inserted);
            }
        } catch (Exception e) {
            log.warn("补全智联城市编码选项失败: {}", e.getMessage());
        }
    }

    public boolean existsByJobId(String jobId) {
        if (jobId == null || jobId.trim().isEmpty()) return false;
        QueryWrapper<ZhilianJobDataEntity> w = new QueryWrapper<>();
        w.eq("job_id", jobId).last("LIMIT 1");
        Long c = zhilianJobDataMapper.selectCount(w);
        return c != null && c > 0;
    }

    public boolean existsByTitleAndCompany(String jobTitle, String companyName) {
        if (jobTitle == null || companyName == null) return false;
        QueryWrapper<ZhilianJobDataEntity> w = new QueryWrapper<>();
        w.eq("job_title", jobTitle).eq("company_name", companyName).last("LIMIT 1");
        Long c = zhilianJobDataMapper.selectCount(w);
        return c != null && c > 0;
    }

    public void insertJob(ZhilianJobDataEntity entity) {
        if (entity == null) return;
        LocalDateTime now = LocalDateTime.now();
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        if (entity.getDeliveryStatus() == null) entity.setDeliveryStatus("未投递");
        zhilianJobDataMapper.insert(entity);
    }

    public void markDeliveredByJobId(String jobId) {
        updateStatusByJobId(jobId, "已投递");
    }

    public void markDeliveredByTitleAndCompany(String jobTitle, String companyName) {
        updateStatusByTitleAndCompany(jobTitle, companyName, "已投递");
    }

    public void markFilteredByJobId(String jobId) {
        updateStatusByJobId(jobId, "已过滤");
    }

    public void markFilteredByTitleAndCompany(String jobTitle, String companyName) {
        updateStatusByTitleAndCompany(jobTitle, companyName, "已过滤");
    }

    public void markFailedByJobId(String jobId) {
        updateStatusByJobId(jobId, "投递失败");
    }

    public void markFailedByTitleAndCompany(String jobTitle, String companyName) {
        updateStatusByTitleAndCompany(jobTitle, companyName, "投递失败");
    }

    /** 根据 job_id 判断是否已投递（delivery_status = 已投递） */
    public boolean isDeliveredByJobId(String jobId) {
        if (jobId == null || jobId.trim().isEmpty() || zhilianJobDataMapper == null) return false;
        try {
            QueryWrapper<ZhilianJobDataEntity> w = new QueryWrapper<>();
            w.eq("job_id", jobId.trim()).last("LIMIT 1");
            ZhilianJobDataEntity entity = zhilianJobDataMapper.selectOne(w);
            return entity != null && "已投递".equals(entity.getDeliveryStatus());
        } catch (Exception e) {
            log.warn("查询智联投递状态失败 jobId={}: {}", jobId, e.getMessage());
            return false;
        }
    }

    public boolean isDeliveredByTitleAndCompany(String jobTitle, String companyName) {
        if (jobTitle == null || companyName == null || zhilianJobDataMapper == null) return false;
        try {
            QueryWrapper<ZhilianJobDataEntity> w = new QueryWrapper<>();
            w.eq("job_title", jobTitle).eq("company_name", companyName).last("LIMIT 1");
            ZhilianJobDataEntity entity = zhilianJobDataMapper.selectOne(w);
            return entity != null && "已投递".equals(entity.getDeliveryStatus());
        } catch (Exception e) {
            log.warn("查询智联投递状态失败 title={}: {}", jobTitle, e.getMessage());
            return false;
        }
    }

    private void updateStatusByJobId(String jobId, String status) {
        if (jobId == null || jobId.trim().isEmpty()) return;
        ZhilianJobDataEntity upd = new ZhilianJobDataEntity();
        upd.setDeliveryStatus(status);
        upd.setUpdateTime(LocalDateTime.now());
        UpdateWrapper<ZhilianJobDataEntity> uw = new UpdateWrapper<>();
        uw.eq("job_id", jobId.trim());
        zhilianJobDataMapper.update(upd, uw);
    }

    private void updateStatusByTitleAndCompany(String jobTitle, String companyName, String status) {
        if (jobTitle == null || companyName == null) return;
        ZhilianJobDataEntity upd = new ZhilianJobDataEntity();
        upd.setDeliveryStatus(status);
        upd.setUpdateTime(LocalDateTime.now());
        UpdateWrapper<ZhilianJobDataEntity> uw = new UpdateWrapper<>();
        uw.eq("job_title", jobTitle).eq("company_name", companyName);
        zhilianJobDataMapper.update(upd, uw);
    }


    // ==================== 投递分析（Dashboard）与列表 ====================

    /** 薪资解析结果 */
    public static class SalaryInfo {
        public Integer minK;      // 最小K（单位：K/月）
        public Integer maxK;      // 最大K（单位：K/月）
        public Integer months;    // 月数（默认12）
        public Double medianK;    // 中位数K
        public Long annualTotal;  // 年包（单位：元）
    }

    /**
     * 解析薪资字符串为月薪 K 区间与中位数。
     * 支持：10-20K、10k-20k、1万-1.5万、1-1.5万/月、8千-1.2万、15-25K·14薪、
     * 200元/天、15-25万/年、10000-20000元/月、30K·15薪 等；面议/无法解析返回 null。
     */
    public static SalaryInfo parseSalary(String salary) {
        double[] range = parseMonthlySalaryKRange(salary);
        if (range == null) return null;
        int months = 12;
        java.util.regex.Matcher mMonths = java.util.regex.Pattern.compile("([0-9]{1,2})\\s*薪").matcher(salary);
        if (mMonths.find()) {
            try {
                int parsed = Integer.parseInt(mMonths.group(1));
                if (parsed > 0) months = parsed;
            } catch (Exception ignored) {}
        }
        double minKExact = range[0];
        double maxKExact = range[1];
        SalaryInfo info = new SalaryInfo();
        info.minK = (int) Math.round(minKExact);
        info.maxK = (int) Math.round(maxKExact);
        info.months = months;
        info.medianK = Math.round(((minKExact + maxKExact) / 2.0) * 100.0) / 100.0;
        info.annualTotal = Math.round(info.medianK * 1000 * info.months);
        return info;
    }

    /** 解析岗位薪资为 K/月 闭区间 [minK, maxK]，供分析与过滤器复用 */
    public static double[] parseMonthlySalaryKRange(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || s.contains("面议")) return null;
        s = s.replaceAll("[\\s\\u3000]+", "")
                .replace('－', '-')
                .replace('—', '-')
                .replace('–', '-')
                .replace('～', '~')
                .replace('~', '-')
                .replace("至", "-")
                .replace("到", "-")
                .replaceAll("[0-9]{1,2}薪", "");

        String lower = s.toLowerCase(Locale.ROOT);
        boolean perDay = lower.contains("/天") || lower.contains("/日") || lower.contains("每天");
        boolean perYear = lower.contains("/年") || lower.contains("年薪") || lower.contains("每年");
        boolean hasWan = s.contains("万");
        boolean hasQian = s.contains("千");
        boolean hasK = lower.contains("k");
        boolean hasYuan = s.contains("元");

        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(\\d+(?:\\.\\d+)?)(万|千|[kK]|元)?").matcher(s);
        List<Double> values = new ArrayList<>();
        List<String> units = new ArrayList<>();
        while (matcher.find() && values.size() < 2) {
            try {
                values.add(Double.parseDouble(matcher.group(1)));
                units.add(matcher.group(2));
            } catch (Exception ignored) {}
        }
        if (values.isEmpty()) return null;
        double v1 = values.get(0);
        double v2 = values.size() >= 2 ? values.get(1) : v1;
        String u1 = units.get(0);
        String u2 = units.size() >= 2 ? units.get(1) : null;

        double minK = convertEndpointToMonthlyK(v1, u1, perDay, perYear, hasWan, hasQian, hasK, hasYuan);
        double maxK = convertEndpointToMonthlyK(v2, u2, perDay, perYear, hasWan, hasQian, hasK, hasYuan);
        if (minK < 0 || maxK < 0 || Double.isNaN(minK) || Double.isNaN(maxK)) return null;
        if (minK > maxK) {
            double tmp = minK;
            minK = maxK;
            maxK = tmp;
        }
        return new double[]{minK, maxK};
    }

    private static double convertEndpointToMonthlyK(double value, String unit, boolean perDay, boolean perYear,
                                                    boolean hasWan, boolean hasQian, boolean hasK, boolean hasYuan) {
        if ("万".equals(unit)) {
            return perYear ? value * 10.0 / 12.0 : value * 10.0;
        }
        if ("千".equals(unit) || (unit != null && unit.equalsIgnoreCase("k"))) {
            return perYear ? value / 12.0 : value;
        }
        if ("元".equals(unit) || (unit == null && (perDay || hasYuan))) {
            if (perDay) return value * 21.75 / 1000.0;
            if (perYear) return value / 12.0 / 1000.0;
            return value / 1000.0;
        }
        // 无单独单位时：区间共享右侧单位（如 1-1.5万、8-12千）
        double factor;
        if (hasWan) factor = 10.0;
        else if (hasQian || hasK) factor = 1.0;
        else if (hasYuan || value > 200) factor = 1.0 / 1000.0;
        else factor = 1.0;
        return perYear ? value * factor / 12.0 : value * factor;
    }

    /** KPI 指标 */
    public static class Kpi {
        public long total;
        public long delivered;
        public long pending;
        public long filtered; // 智联暂不区分，置0或来源于 delivery_status
        public long failed;   // 智暂不区分，置0或来源于 delivery_status
        public Double avgMonthlyK; // 平均中位数K
    }

    /** 通用 name-value 项 */
    public static class NameValue { public String name; public long value; public NameValue(){} public NameValue(String n,long v){name=n;value=v;} }
    /** 薪资桶 */
    public static class BucketValue { public String bucket; public long value; public BucketValue(){} public BucketValue(String b,long v){bucket=b;value=v;} }

    /** 图表集合 */
    public static class Charts {
        public List<NameValue> byStatus;
        public List<NameValue> byCity;
        public List<NameValue> byCompany;
        public List<NameValue> byExperience;
        public List<NameValue> byDegree;
        public List<BucketValue> salaryBuckets;
        public List<NameValue> dailyTrend; // date 作为 name
    }

    /** 统计响应 */
    public static class StatsResponse { public Kpi kpi; public Charts charts; }

    /** 获取智联投递统计（带筛选） */
    public StatsResponse getZhilianStats(
            List<String> statuses,
            String location,
            String experience,
            String degree,
            Double minK,
            Double maxK,
            String keyword
    ) {
        return getZhilianStats(statuses, location, experience, degree, minK, maxK, keyword, null, null);
    }

    /** 获取智联投递统计（带筛选，支持按投递/更新时间范围筛选） */
    public StatsResponse getZhilianStats(
            List<String> statuses,
            String location,
            String experience,
            String degree,
            Double minK,
            Double maxK,
            String keyword,
            String startTime,
            String endTime
    ) {
        QueryWrapper<ZhilianJobDataEntity> wrapper = new QueryWrapper<>();
        if (statuses != null && !statuses.isEmpty()) {
            wrapper.in("delivery_status", statuses.stream().filter(Objects::nonNull).map(String::trim).collect(Collectors.toSet()));
        }
        if (location != null && !location.trim().isEmpty()) wrapper.eq("location", location.trim());
        if (experience != null && !experience.trim().isEmpty()) wrapper.eq("experience", experience.trim());
        if (degree != null && !degree.trim().isEmpty()) wrapper.eq("degree", degree.trim());
        if (keyword != null && !keyword.trim().isEmpty()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like("company_name", kw)
                    .or().like("job_title", kw));
        }

        wrapper.orderByDesc("create_time");
        List<ZhilianJobDataEntity> all = zhilianJobDataMapper.selectList(wrapper);

        LocalDate startDate = parseFilterDate(startTime);
        LocalDate endDate = parseFilterDate(endTime);
        List<ZhilianJobDataEntity> filtered = new ArrayList<>();
        for (ZhilianJobDataEntity e : all) {
            if (!inTimeRange(e.getUpdateTime(), startDate, endDate)) continue;
            if (minK == null && maxK == null) {
                filtered.add(e);
            } else {
                SalaryInfo info = parseSalary(e.getSalary());
                if (info == null || info.medianK == null) continue;
                boolean ok = true;
                if (minK != null) ok = ok && (info.medianK >= minK);
                if (maxK != null) ok = ok && (info.medianK <= maxK);
                if (ok) filtered.add(e);
            }
        }

        Kpi kpi = new Kpi();
        kpi.total = filtered.size();
        kpi.delivered = filtered.stream().filter(e -> "已投递".equals(nullSafe(e.getDeliveryStatus()))).count();
        kpi.pending = filtered.stream().filter(e -> "未投递".equals(nullSafe(e.getDeliveryStatus()))).count();
        kpi.filtered = filtered.stream().filter(e -> "已过滤".equals(nullSafe(e.getDeliveryStatus()))).count();
        kpi.failed = filtered.stream().filter(e -> "投递失败".equals(nullSafe(e.getDeliveryStatus()))).count();
        {
            List<Double> medians = new ArrayList<>();
            for (ZhilianJobDataEntity e : filtered) {
                SalaryInfo info = parseSalary(e.getSalary());
                if (info == null || info.medianK == null) continue;
                medians.add(info.medianK);
            }
            kpi.avgMonthlyK = medians.isEmpty() ? null : medians.stream().mapToDouble(d -> d).average().orElse(0.0);
        }

        Charts charts = new Charts();
        charts.byStatus = new ArrayList<>();
        charts.byCity = new ArrayList<>();
        charts.byCompany = new ArrayList<>();
        charts.byExperience = new ArrayList<>();
        charts.byDegree = new ArrayList<>();
        charts.salaryBuckets = new ArrayList<>();
        charts.dailyTrend = new ArrayList<>();

        Map<String, Long> byStatus = filtered.stream()
                .collect(Collectors.groupingBy(e -> nullSafe(e.getDeliveryStatus()), Collectors.counting()));
        byStatus.forEach((k, v) -> charts.byStatus.add(new NameValue(k, v)));

        Map<String, Long> byCity = filtered.stream()
                .filter(e -> e.getLocation() != null && !e.getLocation().trim().isEmpty())
                .collect(Collectors.groupingBy(e -> nullSafe(e.getLocation()), Collectors.counting()));
        byCity.forEach((k, v) -> charts.byCity.add(new NameValue(k, v)));

        Map<String, Long> byCompany = filtered.stream()
                .filter(e -> e.getCompanyName() != null && !e.getCompanyName().trim().isEmpty())
                .collect(Collectors.groupingBy(e -> nullSafe(e.getCompanyName()), Collectors.counting()));
        byCompany.forEach((k, v) -> charts.byCompany.add(new NameValue(k, v)));

        Map<String, Long> byExp = filtered.stream()
                .filter(e -> e.getExperience() != null && !e.getExperience().trim().isEmpty())
                .collect(Collectors.groupingBy(e -> nullSafe(e.getExperience()), Collectors.counting()));
        byExp.forEach((k, v) -> charts.byExperience.add(new NameValue(k, v)));

        Map<String, Long> byDegree = filtered.stream()
                .filter(e -> e.getDegree() != null && !e.getDegree().trim().isEmpty())
                .collect(Collectors.groupingBy(e -> nullSafe(e.getDegree()), Collectors.counting()));
        byDegree.forEach((k, v) -> charts.byDegree.add(new NameValue(k, v)));

        // 每日趋势（按日期聚合 create_time）
        Map<String, Long> byDay = filtered.stream()
                .filter(e -> e.getCreateTime() != null)
                .collect(Collectors.groupingBy(e -> e.getCreateTime().toLocalDate().toString(), Collectors.counting()));
        byDay.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(en -> charts.dailyTrend.add(new NameValue(en.getKey(), en.getValue())));

        // 薪资桶
        long b0_10=0,b10_15=0,b15_20=0,b20_top=0,b_ge_top=0;
        double maxMedian = 0.0;
        List<Double> medians = new ArrayList<>();
        for (ZhilianJobDataEntity e : filtered) {
            SalaryInfo info = parseSalary(e.getSalary());
            if (info == null || info.medianK == null) continue;
            double m = info.medianK;
            medians.add(m);
            if (m > maxMedian) maxMedian = m;
        }
        int topEdge = (int) Math.ceil(maxMedian / 5.0) * 5;
        if (topEdge <= 20) topEdge = 25;
        for (double m : medians) {
            if (m < 10) b0_10++;
            else if (m < 15) b10_15++;
            else if (m < 20) b15_20++;
            else if (m < topEdge) b20_top++;
            else b_ge_top++;
        }
        charts.salaryBuckets.add(new BucketValue("0-10K", b0_10));
        charts.salaryBuckets.add(new BucketValue("10-15K", b10_15));
        charts.salaryBuckets.add(new BucketValue("15-20K", b15_20));
        charts.salaryBuckets.add(new BucketValue("20-" + topEdge + "K", b20_top));
        charts.salaryBuckets.add(new BucketValue(">=" + topEdge + "K", b_ge_top));

        StatsResponse resp = new StatsResponse();
        resp.kpi = kpi;
        resp.charts = charts;
        return resp;
    }

    /** 列表查询（分页 + 筛选 + 关键词 + 薪资区间基于中位数K） */
    public PagedResult listZhilianJobs(
            List<String> statuses,
            String location,
            String experience,
            String degree,
            Double minK,
            Double maxK,
            String keyword,
            int page,
            int size
    ) {
        return listZhilianJobs(statuses, location, experience, degree, minK, maxK, keyword, page, size, null, null);
    }

    /** 列表查询（分页 + 筛选 + 关键词 + 薪资区间基于中位数K + 投递/更新时间范围） */
    public PagedResult listZhilianJobs(
            List<String> statuses,
            String location,
            String experience,
            String degree,
            Double minK,
            Double maxK,
            String keyword,
            int page,
            int size,
            String startTime,
            String endTime
    ) {
        if (page <= 0) page = 1;
        if (size <= 0) size = 20;

        QueryWrapper<ZhilianJobDataEntity> wrapper = new QueryWrapper<>();
        if (statuses != null && !statuses.isEmpty()) {
            wrapper.in("delivery_status", statuses.stream().filter(Objects::nonNull).map(String::trim).collect(Collectors.toSet()));
        }
        if (location != null && !location.trim().isEmpty()) wrapper.eq("location", location.trim());
        if (experience != null && !experience.trim().isEmpty()) wrapper.eq("experience", experience.trim());
        if (degree != null && !degree.trim().isEmpty()) wrapper.eq("degree", degree.trim());

        if (keyword != null && !keyword.trim().isEmpty()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like("company_name", kw)
                    .or().like("job_title", kw));
        }

        wrapper.orderByDesc("create_time");
        List<ZhilianJobDataEntity> all = zhilianJobDataMapper.selectList(wrapper);

        LocalDate startDate = parseFilterDate(startTime);
        LocalDate endDate = parseFilterDate(endTime);
        List<ZhilianJobDataEntity> filtered = new ArrayList<>();
        for (ZhilianJobDataEntity e : all) {
            if (!inTimeRange(e.getUpdateTime(), startDate, endDate)) continue;
            if (minK == null && maxK == null) {
                filtered.add(e);
            } else {
                SalaryInfo info = parseSalary(e.getSalary());
                if (info == null || info.medianK == null) continue;
                boolean ok = true;
                if (minK != null) ok = ok && (info.medianK >= minK);
                if (maxK != null) ok = ok && (info.medianK <= maxK);
                if (ok) filtered.add(e);
            }
        }

        int total = filtered.size();
        int from = Math.min(total, Math.max(0, (page - 1) * size));
        int to = Math.min(total, from + size);

        PagedResult pr = new PagedResult();
        pr.items = filtered.subList(from, to);
        pr.total = total;
        pr.page = page;
        pr.size = size;
        return pr;
    }

    public static class PagedResult {
        public List<ZhilianJobDataEntity> items;
        public long total;
        public int page;
        public int size;
    }

    private static String nullSafe(String s) { return s == null ? "" : s.trim(); }

    private static LocalDate parseFilterDate(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        try {
            return LocalDate.parse(t);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 判断时间是否落在 [start 00:00, end+1 00:00) 区间内。
     * 未设置范围时不过滤；设置了范围但时间为 null 时视为不匹配。
     */
    private static boolean inTimeRange(LocalDateTime time, LocalDate start, LocalDate end) {
        if (start == null && end == null) return true;
        if (time == null) return false;
        if (start != null && time.isBefore(start.atStartOfDay())) return false;
        if (end != null && !time.isBefore(end.plusDays(1).atStartOfDay())) return false;
        return true;
    }
}