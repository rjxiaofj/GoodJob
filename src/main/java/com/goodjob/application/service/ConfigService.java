// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.application.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.goodjob.application.entity.ConfigEntity;
import com.goodjob.application.mapper.ConfigMapper;
import com.goodjob.application.entity.LiepinConfigEntity;
import com.goodjob.application.service.LiepinService;
import com.goodjob.application.service.BossService;
import com.goodjob.application.service.ZhilianService;
import com.goodjob.application.service.Job51Service;
import com.goodjob.worker.boss.BossConfig;
import com.goodjob.worker.job51.Job51Config;
import com.goodjob.worker.liepin.LiepinConfig;
import com.goodjob.worker.zhilian.ZhilianConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 配置服务类
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConfigService {
    private final ConfigMapper configMapper;
    private final LiepinService liepinService;
    private final BossService bossService;
    private final ZhilianService zhilianService;
    private final Job51Service job51Service;

    /**
     * 获取所有配置（以Map形式返回）
     * @return 配置Map，key为config_key，value为config_value
     */
    public Map<String, String> getAllConfigsAsMap() {
        List<ConfigEntity> configs = configMapper.selectList(null);
        Map<String, String> configMap = new HashMap<>();

        for (ConfigEntity config : configs) {
            configMap.put(config.getConfigKey(), config.getConfigValue());
        }

        return configMap;
    }

    /**
     * 获取所有配置
     * @return 配置列表
     */
    public List<ConfigEntity> getAllConfigs() {
        return configMapper.selectList(null);
    }

    /**
     * 根据配置键获取配置
     * @param configKey 配置键
     * @return 配置实体
     */
    public ConfigEntity getConfigByKey(String configKey) {
        LambdaQueryWrapper<ConfigEntity> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ConfigEntity::getConfigKey, configKey);
        return configMapper.selectOne(queryWrapper);
    }

    /**
     * 根据分类获取配置列表
     * @param category 分类
     * @return 配置列表
     */
    public List<ConfigEntity> getConfigsByCategory(String category) {
        LambdaQueryWrapper<ConfigEntity> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ConfigEntity::getCategory, category);
        return configMapper.selectList(queryWrapper);
    }

    /**
     * 根据配置键获取配置值（可能为null）
     * @param configKey 配置键
     * @return 配置值或null
     */
    public String getConfigValue(String configKey) {
        ConfigEntity entity = getConfigByKey(configKey);
        return entity != null ? entity.getConfigValue() : null;
    }

    /**
     * 根据配置键获取必填配置值（缺失或空则抛异常）
     * @param configKey 配置键
     * @return 配置值（非空）
     * @throws IllegalStateException 当配置缺失或空白时抛出
     */
    public String requireConfigValue(String configKey) {
        String value = getConfigValue(configKey);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("缺少必要配置: " + configKey);
        }
        return value;
    }

    /**
     * 获取AI调用所需的基础配置（BASE_URL, API_KEY, MODEL）
     * @return 配置Map，包含 BASE_URL, API_KEY, MODEL 键
     */
    public Map<String, String> getAiConfigs() {
        Map<String, String> result = new HashMap<>();
        String baseUrl = requireConfigValue("BASE_URL");
        String apiKey = requireConfigValue("API_KEY");
        String model = requireConfigValue("MODEL");
        result.put("BASE_URL", baseUrl);
        result.put("API_KEY", apiKey);
        result.put("MODEL", model);
        return result;
    }

    /**
     * 批量更新配置，键不存在时自动新增
     * @param configMap 配置Map，key为config_key，value为config_value
     * @return 成功写入的配置数量
     */
    @Transactional
    public int batchUpdateConfigs(Map<String, String> configMap) {
        int updateCount = 0;

        for (Map.Entry<String, String> entry : configMap.entrySet()) {
            if (upsertConfig(entry.getKey(), entry.getValue())) {
                updateCount++;
            }
        }

        return updateCount;
    }

    /**
     * 更新单个配置，键不存在时自动新增
     * @param configKey 配置键
     * @param configValue 配置值
     * @return 是否写入成功
     */
    @Transactional
    public boolean updateConfig(String configKey, String configValue) {
        return upsertConfig(configKey, configValue);
    }

    /**
     * 写入一个配置项：存在则更新，不存在则新增。
     * <p>
     * 这里必须是 upsert 而不是单纯的 update。config 表里的键（BASE_URL、API_KEY、
     * MODEL、HOOK_URL、BOT_IS_SEND）原先依赖数据库文件预先带好，一旦某个键不存在，
     * 旧实现只打一行 warn 就返回 false，接口在前端看来是保存成功了，实际一个字都没
     * 落库，而读取侧 requireConfigValue 会持续抛"缺少必要配置"——用户根本查不出原因。
     * 新增配置键时同样会踩这个坑：老用户的库里没有那一行，写入就静默失败。
     */
    private boolean upsertConfig(String configKey, String configValue) {
        if (configKey == null || configKey.isBlank()) {
            log.warn("配置键为空，跳过写入");
            return false;
        }

        ConfigEntity config = getConfigByKey(configKey);

        if (config != null) {
            config.setConfigValue(configValue);
            config.setUpdatedAt(LocalDateTime.now());
            if (configMapper.updateById(config) > 0) {
                log.info("更新配置: {}", configKey);
                return true;
            }
            log.warn("更新配置失败: {}", configKey);
            return false;
        }

        ConfigEntity created = new ConfigEntity();
        created.setConfigKey(configKey);
        created.setConfigValue(configValue);
        created.setConfigType("string");
        created.setCategory("custom");
        created.setDescription("由配置接口自动创建");
        created.setCreatedAt(LocalDateTime.now());
        created.setUpdatedAt(LocalDateTime.now());

        if (configMapper.insert(created) > 0) {
            log.info("配置键不存在，已自动创建: {}", configKey);
            return true;
        }
        log.warn("创建配置失败: {}", configKey);
        return false;
    }

    /**
     * 创建新配置
     * @param config 配置实体
     * @return 是否创建成功
     */
    @Transactional
    public boolean createConfig(ConfigEntity config) {
        config.setCreatedAt(LocalDateTime.now());
        config.setUpdatedAt(LocalDateTime.now());

        int result = configMapper.insert(config);

        if (result > 0) {
            log.info("创建配置成功: {} = {}", config.getConfigKey(), config.getConfigValue());
            return true;
        }

        return false;
    }

    /**
     * 统一入口：从专表 liepin_config 读取并构建 LiepinConfig
     * 说明：每个平台维持专表，由 ConfigService 暴露统一读取方法供 Worker 使用。
     */
    public LiepinConfig getLiepinConfig() {
        LiepinConfigEntity entity = liepinService.getFirstConfig();

        LiepinConfig config = new LiepinConfig();

        // 关键词解析：支持逗号、中文逗号、或 [a,b] 格式
        java.util.List<String> keywords = new java.util.ArrayList<>();
        if (entity != null && entity.getKeywords() != null) {
            String raw = entity.getKeywords().trim();
            raw = raw.replace('，', ',');
            if (raw.startsWith("[") && raw.endsWith("]")) {
                raw = raw.substring(1, raw.length() - 1);
            }
            for (String s : raw.split(",")) {
                String t = s.trim();
                if (!t.isEmpty()) keywords.add(t);
            }
        }
        config.setKeywords(keywords);

        // 城市编码：允许传中文名或代码；中文名映射为代码；缺省视为不限
        String cityCode = "";
        if (entity != null && entity.getCity() != null && !entity.getCity().trim().isEmpty()) {
            String rawCity = entity.getCity().trim();
            cityCode = resolveLiepinCityCode(rawCity);
            // 保存规范化城市名供 Worker 本地城市过滤使用（编码可能被回退成全国 410，不能用编码反推）
            config.setCityName(LiepinService.normalizeCityName(rawCity));
        }
        config.setCityCode(cityCode);

        // 薪资统一联动：前端只保留一个「期望薪资（K）」（expectedSalary），
        // 优先读取 expectedSalary，为空时回退旧字段 salaryCode；
        // 归一化后 expectedSalary 存 min-max（本地过滤），salary 存 min$max（搜索 URL 拼接）。
        String rawSalary = entity != null ? entity.getExpectedSalary() : null;
        if (rawSalary == null || rawSalary.trim().isEmpty()) {
            rawSalary = entity != null ? entity.getSalaryCode() : null;
        }
        String[] salaryRange = normalizeLiepinSalaryRange(rawSalary);
        if (salaryRange == null) {
            config.setExpectedSalary("");
            config.setSalary("");
        } else {
            config.setExpectedSalary(salaryRange[0] + "-" + salaryRange[1]);
            config.setSalary(salaryRange[0] + "$" + salaryRange[1]);
        }

        // 招呼语与AI开关：从配置实体透传到 Worker 配置对象
        config.setSayHi(entity != null ? entity.getSayHi() : null);
        config.setEnableAI(entity != null && Boolean.TRUE.equals(entity.getEnableAI()));

        // 与 Boss 对齐的筛选字段：完整透传到 Worker 配置对象
        if (entity != null) {
            config.setExperience(entity.getExperience());
            config.setDegree(entity.getDegree());
            config.setIndustry(entity.getIndustry());
            config.setScale(entity.getScale());
            config.setBlackCompanies(entity.getBlackCompanies());
            config.setBlackRecruiters(entity.getBlackRecruiters());
            config.setBlackJobs(entity.getBlackJobs());
        }

        return config;
    }

    /**
     * 归一化猎聘期望薪资文本为 {min, max}。
     * 支持 5-15、5$15、5~15、5～15、5－15、5—15 等写法（忽略空格与 K 单位），
     * 单值写法（如 15）归一化为 15-15；无法解析（空/无数字）返回 null。
     */
    private static String[] normalizeLiepinSalaryRange(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        s = s.replaceAll("\\s+", "")
                .replace('$', '-')
                .replace('~', '-')
                .replace('～', '-')
                .replace('－', '-')
                .replace('—', '-')
                .replace('–', '-');
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(\\d+(?:\\.\\d+)?)")
                .matcher(s);
        java.util.List<String> numbers = new java.util.ArrayList<>();
        while (matcher.find() && numbers.size() < 2) {
            numbers.add(matcher.group(1));
        }
        if (numbers.isEmpty()) return null;
        String min = numbers.get(0);
        String max = numbers.size() >= 2 ? numbers.get(1) : min;
        // 保证 min <= max，兼容用户输入 15-5 的倒序情况
        if (Double.parseDouble(min) > Double.parseDouble(max)) {
            String tmp = min;
            min = max;
            max = tmp;
        }
        return new String[]{min, max};
    }

    /**
     * 解析猎聘城市编码，避免因数据库缺少城市记录导致投递直接失败。
     * 解析顺序：
     * 1. 规范化城市名（trim 并去掉末尾“市”字）；
     * 2. 优先查询数据库 liepin_option 表；
     * 3. 查不到时兜底查询内置静态城市编码表；
     * 4. 仍查不到且本身是纯数字编码则直接使用；
     * 5. 确实无法识别时记录警告日志并回退全国编码（410），不抛异常中断流程。
     */
    private String resolveLiepinCityCode(String rawCity) {
        String normalized = LiepinService.normalizeCityName(rawCity);
        String code = null;
        try {
            // 1) 优先查询数据库
            code = liepinService.getCodeByTypeAndName("city", normalized);
            if ((code == null || code.isEmpty()) && !normalized.equals(rawCity)) {
                code = liepinService.getCodeByTypeAndName("city", rawCity);
            }
            // 2) 数据库查不到时兜底内置静态城市表
            if (code == null || code.isEmpty()) {
                String builtin = LiepinService.getBuiltinCityCode(normalized);
                if (builtin == null) {
                    builtin = LiepinService.getBuiltinCityCode(rawCity);
                }
                if (builtin != null && !builtin.isEmpty()) {
                    code = builtin;
                }
            }
            // 3) 如果输入本身就是数据库中存在的城市代码，则直接使用
            if (code == null || code.isEmpty()) {
                String maybeName = liepinService.getNameByTypeAndCode("city", rawCity);
                if (maybeName != null && !maybeName.isEmpty() && !maybeName.equals(rawCity)) {
                    code = rawCity;
                }
            }
        } catch (Exception e) {
            // 数据库查询异常时继续走兜底逻辑
            log.warn("查询猎聘城市编码失败（城市：{}）: {}", rawCity, e.getMessage());
        }
        // 4) 纯数字编码直接使用
        if (code == null || code.isEmpty()) {
            if (rawCity.matches("\\d+")) {
                code = rawCity;
            }
        }
        // 5) 仍无法识别：记录清晰警告并回退全国编码，避免用户填写城市后直接崩溃
        if (code == null || code.isEmpty()) {
            log.warn("未能识别猎聘城市「{}」，已回退为全国（410），请检查城市名称或补充 liepin_option 城市编码",
                    rawCity);
            code = "410";
        }
        return code;
    }

    /**
     * 统一入口：从专表 boss_config 读取并构建 BossConfig
     */
    public BossConfig getBossConfig() {
        return bossService.loadBossConfig();
    }

    /**
     * 统一入口：从专表 zhilian_config 读取并构建 ZhilianConfig
     */
    public ZhilianConfig getZhilianConfig() {
        return zhilianService.loadZhilianConfig();
    }

    /**
     * 统一入口：从专表 job51_config 读取并构建 Job51Config
     */
    public Job51Config getJob51Config() {
        return job51Service.loadJob51Config();
    }
}
