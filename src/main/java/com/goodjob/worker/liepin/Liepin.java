// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.liepin;

import com.goodjob.application.entity.AiEntity;
import com.goodjob.application.service.AiService;
import com.goodjob.application.service.ConfigService;
import com.goodjob.application.service.LiepinService;
import com.goodjob.application.entity.LiepinEntity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.options.WaitForSelectorState;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.goodjob.worker.liepin.Locators.*;


/**
 */
@Slf4j
@Component
@Scope("prototype")
public class Liepin {
    static {
        // 在类加载时就设置日志文件名，确保Logger初始化时能获取到正确的属性
        System.setProperty("log.name", "liepin");
    }

    /** 每个关键词默认最大翻页数 */
    private static final int DEFAULT_MAX_PAGE = 50;
    /** 用于从属性文本中提取 jobId 的通用正则（兼容 JSON、转义 JSON 与 scm 字符串） */
    private static final Pattern JOB_ID_PATTERN = Pattern.compile("jobId[^0-9]{0,12}(\\d+)");
    /** 线程安全的 JSON 解析器 */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 卡片上操作按钮的分类结果
     */
    public enum ActionButton {
        /** 可发起新沟通的按钮：聊一聊 / 立即沟通 */
        CHAT,
        /** 已有会话的按钮：继续聊 / 继续沟通 */
        CONTINUE,
        /** 其他无关按钮：收藏、举报等 */
        OTHER
    }

    /**
     * 卡片内按钮的查找结果（同时保留按钮引用、分类与文本）
     */
    private static class ActionButtonHolder {
        final Locator button;
        final ActionButton action;
        final String text;

        ActionButtonHolder(Locator button, ActionButton action, String text) {
            this.button = button;
            this.action = action;
            this.text = text;
        }
    }

    private int maxPage = DEFAULT_MAX_PAGE;
    /** 当前处理到的页码（从 0 开始），用于状态追踪与重置 */
    private int currentPage = 0;
    private final List<String> resultList = new ArrayList<>();
    private final List<LiepinEntity> lastApiEntities = new ArrayList<>();
    private boolean monitoringRegistered = false;
    /** 是否触发日沟通上限或风控限制：触发后应立即终止当前页及后续关键词循环 */
    @Getter
    private boolean reachedDailyLimit = false;
    /** 登录态是否失效：失效后应立即终止投递 */
    @Getter
    private boolean loginInvalid = false;
    @Setter
    private LiepinConfig config;
    @Getter
    private Date startDate;
    @Setter
    private Page page;
    @Autowired
    private LiepinService liepinService;

    /** AI服务（可选注入：纯单元测试直接 new Liepin() 时不依赖 Spring 容器） */
    @Autowired(required = false)
    private AiService aiService;

    /** 配置服务（可选注入，便于在投递时读取最新配置） */
    @Autowired(required = false)
    private ConfigService configService;

    public interface ProgressCallback {
        void onProgress(String message, Integer current, Integer total);
    }

    @Setter
    private ProgressCallback progressCallback;
    @Setter
    private Supplier<Boolean> shouldStopCallback;

    public void prepare() {
        this.startDate = new Date();
        // 每次任务开始前重置全部运行状态，避免上一次任务的数据或上限标记残留
        this.resultList.clear();
        this.lastApiEntities.clear();
        this.maxPage = DEFAULT_MAX_PAGE;
        this.currentPage = 0;
        this.reachedDailyLimit = false;
        this.loginInvalid = false;

        // 监控猎聘接口请求与返回，输出被拦截的URL（精确匹配PC搜索相关接口）
        if (page != null && !monitoringRegistered) {
            // 请求拦截日志（仅搜索岗位接口）
            page.onRequest(req -> {
                try {
                    String url = req.url();
                    if (url != null && url.contains("com.liepin.searchfront4c.pc-search-job")
                            && !url.contains("com.liepin.searchfront4c.pc-search-job-cond-init")) {
                        // log.info("[拦截][请求] {}", url);
                    }
                } catch (Exception ignored) {}
            });
            page.onResponse((Response response) -> {
                try {
                    String url = response.url();
                    if (url != null && response.status() == 200 &&
                            url.contains("com.liepin.searchfront4c.pc-search-job") &&
                            !url.contains("com.liepin.searchfront4c.pc-search-job-cond-init")) {
                        log.info("[拦截][响应] {}", url);
                        String contentType = null;
                        try { contentType = response.headers().get("content-type"); } catch (Exception ignored) {}
                        if (contentType == null || contentType.contains("application/json")) {
                            String text = response.text();
                            if (text != null && !text.isEmpty()) {
                                // 尝试解析，若结构不符合则在方法内直接返回
                                parseAndPersistLiepinData(text);
                            }
                        }
                    }
                } catch (Exception e) {
                    log.warn("监控猎聘接口响应时发生错误: {}", e.getMessage());
                }
            });
            monitoringRegistered = true;
        }
    }

    private void refreshConfigIfAvailable() {
        if (configService == null) return;
        try {
            LiepinConfig latest = configService.getLiepinConfig();
            if (latest != null) {
                this.config = latest;
            }
        } catch (Exception e) {
            log.debug("刷新猎聘配置失败，继续使用启动时配置: {}", e.getMessage());
        }
    }

    public int execute() {
        if (page == null) {
            throw new IllegalStateException("Liepin.page 未设置");
        }
        if (config == null) {
            throw new IllegalStateException("Liepin.config 未设置");
        }

        // 在开始执行前确保已注册接口监听并重置状态
        prepare();

        List<String> keywords = config.getKeywords();
        if (keywords == null || keywords.isEmpty()) {
            log.warn("未配置关键词，执行结束");
            return 0;
        }

        for (String keyword : keywords) {
            if (shouldStop()) {
                info("收到停止指令，提前结束关键词循环");
                break;
            }
            // 每个关键词开始前刷新一次配置，任务运行期间修改的黑名单/城市/筛选条件可立即生效
            refreshConfigIfAvailable();
            keywords = config.getKeywords();
            // 触发日上限、风控或登录失效后，不再继续后续关键词
            if (reachedDailyLimit || loginInvalid) {
                info("触发沟通上限/风控或登录失效，提前结束关键词循环");
                break;
            }
            String cleanKeyword = cleanKeyword(keyword);
            if (cleanKeyword.isEmpty()) {
                log.info("忽略空关键词: {}", keyword);
                continue;
            }
            try {
                submit(keyword);
            } catch (Exception e) {
                // submit 内部已做异常捕获，这里再兜底一层，保证单个关键词失败不影响后续关键词
                log.error("关键词【{}】执行失败，继续下一个关键词: {}", cleanKeyword, e.getMessage(), e);
            }
        }
        return resultList.size();
    }

    // ========== 关键词清洗与搜索 URL 构建 ==========

    /**
     * 清洗关键词：去掉首尾空白与双引号（含中文弯引号）
     */
    static String cleanKeyword(String keyword) {
        if (keyword == null) {
            return "";
        }
        return keyword.replace("\"", "")
                .replace("\u201C", "")
                .replace("\u201D", "")
                .trim();
    }

    /**
     * 构建搜索 URL（包级可见，便于单元测试）
     * 对关键词、城市编码、薪资参数均做 trim 与 UTF-8 URL 编码，空参数忽略。
     */
    String buildSearchUrl(String keyword) {
        return buildSearchUrl(keyword,
                config == null ? null : config.getCityCode(),
                config == null ? null : config.getSalary());
    }

    /**
     * 构建搜索 URL 的静态实现，便于测试和复用
     */
    static String buildSearchUrl(String keyword, String cityCode, String salary) {
        StringBuilder sb = new StringBuilder("https://www.liepin.com/zhaopin/?");
        String city = trimToNull(cityCode);
        if (city != null) {
            String encodedCity = encodeParam(city);
            sb.append("city=").append(encodedCity).append("&");
            sb.append("dq=").append(encodedCity).append("&");
        }
        String salaryParam = trimToNull(salary);
        if (salaryParam != null) {
            sb.append("salary=").append(encodeParam(salaryParam)).append("&");
        }
        sb.append("currentPage=0");
        String cleanKeyword = cleanKeyword(keyword);
        // 空关键词不拼接 key 参数
        if (!cleanKeyword.isEmpty()) {
            sb.append("&key=").append(encodeParam(cleanKeyword));
        }
        return sb.toString();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String encodeParam(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    // ========== 纯逻辑辅助方法（便于单元测试） ==========

    /**
     * 解析本次投递应发送的招呼语（包级可见，便于单元测试）。
     * <ul>
     *     <li>开启 AI 且 AiService 可用、存在技能介绍时，调用 AI 生成个性化招呼语；</li>
     *     <li>AI 调用失败或返回空白时，优雅降级为配置的自定义招呼语；</li>
     *     <li>未开启 AI 时直接返回清洗后的自定义招呼语；</li>
     *     <li>最终为空则返回 null，沿用猎聘默认打招呼行为。</li>
     * </ul>
     */
    String resolveGreetingMessage(String jobName, String companyName, String salary) {
        // 清洗自定义招呼语（去首尾空白、多余换行与包裹引号）
        String baseSayHi = config == null ? null : sanitizeGreeting(config.getSayHi());
        boolean enableAI = config != null && Boolean.TRUE.equals(config.getEnableAI());
        if (!enableAI || aiService == null) {
            return baseSayHi;
        }
        try {
            AiEntity aiConfig = aiService.getAiConfig();
            String introduce = aiConfig == null ? null : aiConfig.getIntroduce();
            // 技能介绍为空时不调用 AI，直接使用自定义招呼语
            if (introduce == null || introduce.isBlank()) {
                return baseSayHi;
            }
            String prompt = buildGreetingPrompt(introduce.trim(), jobName, companyName, salary, baseSayHi);
            String generated = sanitizeGreeting(aiService.sendRequest(prompt));
            if (generated != null) {
                return generated;
            }
            log.warn("AI生成的招呼语为空，降级使用自定义招呼语");
            return baseSayHi;
        } catch (Exception e) {
            log.warn("AI生成招呼语失败，降级使用自定义招呼语: {}", e.getMessage());
            return baseSayHi;
        }
    }

    /**
     * 清洗招呼语：去除首尾空白、把换行/连续空白折叠为单个空格，并去掉外层包裹引号。
     * 清洗后为空白时返回 null。
     */
    static String sanitizeGreeting(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        // 去掉 AI 或用户误包裹的首尾成对引号
        while (s.length() >= 2 && (isWrappedBy(s, "\"", "\"")
                || isWrappedBy(s, "'", "'")
                || isWrappedBy(s, "\u201C", "\u201D"))) {
            s = s.substring(1, s.length() - 1).trim();
        }
        // 折叠换行与连续空白，避免输入框内出现异常换行
        s = s.replaceAll("\\s+", " ").trim();
        return s.isEmpty() ? null : s;
    }

    private static boolean isWrappedBy(String text, String prefix, String suffix) {
        return text.startsWith(prefix) && text.endsWith(suffix);
    }

    /**
     * 构造简洁的 AI 招呼语提示词
     */
    private String buildGreetingPrompt(String introduce, String jobName, String companyName, String salary, String reference) {
        StringBuilder sb = new StringBuilder();
        sb.append("请根据以下信息生成一段简洁友好的中文求职打招呼语，不超过80字，只输出招呼语正文，不要添加解释或引号。\n");
        sb.append("个人技能介绍：").append(introduce).append("\n");
        sb.append("目标岗位：").append(jobName == null ? "" : jobName).append("\n");
        sb.append("目标公司：").append(companyName == null ? "" : companyName).append("\n");
        if (salary != null && !salary.isBlank()) {
            sb.append("薪资范围：").append(salary.trim()).append("\n");
        }
        if (reference != null && !reference.isBlank()) {
            sb.append("参考招呼语：").append(reference).append("\n");
        }
        return sb.toString();
    }


    /**
     * 对卡片内所有可见按钮文本进行分类。
     * 优先级：聊一聊/立即沟通 > 继续聊/继续沟通 > 其他（收藏、举报等）。
     */
    static ActionButton classifyActionButton(List<String> buttonTexts) {
        if (buttonTexts == null || buttonTexts.isEmpty()) {
            return ActionButton.OTHER;
        }
        boolean hasContinue = false;
        for (String raw : buttonTexts) {
            if (raw == null) {
                continue;
            }
            String text = raw.trim();
            if (text.isEmpty()) {
                continue;
            }
            // 只要存在可发起新沟通的按钮，优先归类为 CHAT
            if (isChatButtonText(text)) {
                return ActionButton.CHAT;
            }
            if (isContinueButtonText(text)) {
                hasContinue = true;
            }
        }
        return hasContinue ? ActionButton.CONTINUE : ActionButton.OTHER;
    }

    static boolean isChatButtonText(String text) {
        return text != null && (text.contains("聊一聊") || text.contains("立即沟通"));
    }

    static boolean isContinueButtonText(String text) {
        return text != null && (text.contains("继续聊") || text.contains("继续沟通"));
    }

    /**
     * 判断文本中是否包含日沟通上限、风控频率限制或登录失效提示
     */
    static boolean isDailyLimitOrRiskMessage(String text) {
        if (text == null || text.trim().isEmpty()) {
            return false;
        }
        String[] keywords = {
                "今日沟通已达上限",
                "沟通已达上限",
                "已达上限",
                "达到上限",
                "频率过快",
                "操作频繁",
                "操作过于频繁",
                "访问频繁",
                "请稍后再试",
                "登录已失效",
                "登录失效",
                "登录已过期",
                "登录过期",
                "请重新登录",
                "重新登录",
                "扫码登录",
                "未登录",
                "账号异常",
                "账号已被限制"
        };
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断是否为搜索结果空态提示
     */
    static boolean isEmptyStateText(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        return text.contains(EMPTY_STATE_TEXT_1)
                || text.contains(EMPTY_STATE_TEXT_2)
                || text.contains(EMPTY_STATE_TEXT_3);
    }

    /**
     * 从聊天按钮 data-tlg-ext、卡片 data-tlg-ext、卡片 data-tlg-scm 中依次提取 jobId。
     * 支持 URL 编码 JSON、原始 JSON、转义 JSON 以及 scm 查询串等多种格式。
     */
    static Long extractJobIdFromAttributes(String chatExt, String cardExt, String scm) {
        Long id = parseJobIdFromExt(chatExt);
        if (id != null) {
            return id;
        }
        id = parseJobIdFromExt(cardExt);
        if (id != null) {
            return id;
        }
        return parseJobIdFromScm(scm);
    }

    private static Long parseJobIdFromExt(String ext) {
        if (ext == null || ext.trim().isEmpty()) {
            return null;
        }
        String raw = ext.trim();
        // 1) 尝试 URL 解码后按 JSON 解析
        String decoded = raw;
        try {
            decoded = URLDecoder.decode(raw, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            // 非合法 URL 编码时按原始文本处理
        }
        for (String candidate : new String[]{decoded, raw}) {
            try {
                JsonNode node = MAPPER.readTree(candidate);
                JsonNode jobIdNode = node == null ? null : node.path("jobId");
                if (jobIdNode != null && !jobIdNode.isMissingNode() && !jobIdNode.isNull()) {
                    Long parsed = parsePositiveLong(jobIdNode.asText());
                    if (parsed != null) {
                        return parsed;
                    }
                }
            } catch (Exception ignored) {
                // 解析失败则继续尝试正则兜底
            }
        }
        // 2) 正则兜底：兼容转义 JSON（{\"jobId\":\"123\"}）等非标准结构
        return extractJobIdByRegex(decoded, JOB_ID_PATTERN);
    }

    private static Long parseJobIdFromScm(String scm) {
        if (scm == null || scm.trim().isEmpty()) {
            return null;
        }
        return extractJobIdByRegex(scm.trim(), JOB_ID_PATTERN);
    }

    private static Long extractJobIdByRegex(String text, Pattern pattern) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            Matcher matcher = pattern.matcher(text);
            if (matcher.find()) {
                return parsePositiveLong(matcher.group(1));
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static Long parsePositiveLong(String value) {
        if (value == null) {
            return null;
        }
        try {
            long v = Long.parseLong(value.trim());
            return v > 0 ? v : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    // ========== 解析接口JSON并保存到数据库 ==========
    private void parseAndPersistLiepinData(String json) {
        try {
            ObjectMapper mapper = new ObjectMapper();
            JsonNode root = mapper.readTree(json);
            // 兼容两种结构：data.data.jobCardList 或 data.jobCardList
            JsonNode cardList = root.path("data").path("data").path("jobCardList");
            if (!cardList.isArray()) {
                cardList = root.path("data").path("jobCardList");
            }
            if (!cardList.isArray()) {
                return;
            }
            lastApiEntities.clear();
            for (JsonNode item : cardList) {
                JsonNode job = item.path("job");
                JsonNode comp = item.path("comp");
                JsonNode recruiter = item.path("recruiter");

                Long jobId = readLong(job.path("jobId"));
                if (jobId == null) {
                    continue;
                }

                LiepinEntity entity = new LiepinEntity();
                entity.setJobId(jobId);
                entity.setJobTitle(readText(job.path("title")));
                entity.setJobLink(readText(job.path("link")));
                entity.setJobSalaryText(readText(job.path("salary")));
                entity.setJobArea(readText(job.path("dq")));
                entity.setJobEduReq(readText(job.path("requireEduLevel")));
                entity.setJobExpReq(readText(job.path("requireWorkYears")));
                entity.setJobPublishTime(readText(job.path("refreshTime")));

                entity.setCompId(readLong(comp.path("compId")));
                entity.setCompName(readText(comp.path("compName")));
                entity.setCompIndustry(readText(comp.path("compIndustry")));
                entity.setCompScale(readText(comp.path("compScale")));

                entity.setHrId(readText(recruiter.path("recruiterId")));
                entity.setHrName(readText(recruiter.path("recruiterName")));
                entity.setHrTitle(readText(recruiter.path("recruiterTitle")));
                entity.setHrImId(readText(recruiter.path("imId")));

                // 缓存到内存供页面投递显示使用（避免从页面读取文本）
                lastApiEntities.add(entity);
            }
            // 批量持久化：仅不存在时插入，默认 delivered=0
            try {
                if (liepinService != null) {
                    liepinService.insertSnapshotsIfNotExistsBatch(lastApiEntities);
                }
            } catch (Exception e) {
                log.warn("批量保存猎聘岗位数据失败: {}", e.getMessage());
            }
        } catch (Exception e) {
            log.warn("解析猎聘JSON失败: {}", e.getMessage());
        }
    }

    private String readText(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        String v = node.asText();
        return (v == null || v.isEmpty()) ? null : v;
    }

    private Long readLong(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        try {
            if (node.isNumber()) {
                long v = node.asLong();
                return v == 0 ? null : v;
            }
            if (node.isTextual()) {
                String t = node.asText();
                if (t == null || t.isEmpty()) return null;
                long v = Long.parseLong(t.trim());
                return v == 0 ? null : v;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private String safeText(String s) {
        if (s == null) return null;
        return s.replaceAll("\n", " ").replaceAll("【 ", "[").replaceAll(" 】", "]");
    }

    private boolean shouldStop() {
        return shouldStopCallback != null && Boolean.TRUE.equals(shouldStopCallback.get());
    }

    /**
     * 可中断的分片等待：每 200ms 检查一次 shouldStop()，收到停止指令后立即返回。
     * 用于替换内部的 Thread.sleep / PlaywrightUtil.sleep，保证点击暂停后 1 秒内退出。
     */
    private void sleepInterruptibleMillis(long ms) {
        if (ms <= 0) {
            return;
        }
        long deadline = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < deadline) {
            if (shouldStop()) {
                return;
            }
            long remain = deadline - System.currentTimeMillis();
            long chunk = Math.min(200L, remain);
            if (chunk <= 0) {
                break;
            }
            try {
                Thread.sleep(chunk);
            } catch (InterruptedException e) {
                // 恢复中断标记并立即结束等待
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void info(String msg) {
        if (progressCallback != null) {
            progressCallback.onProgress(msg, null, null);
        } else {
            log.info(msg);
        }
    }

    // ========== 关键词投递主流程 ==========

    private void submit(String keyword) {
        String cleanKeyword = cleanKeyword(keyword);
        if (cleanKeyword.isEmpty()) {
            log.info("关键词为空，跳过");
            return;
        }
        // 每个关键词开始前重置分页与当前页状态，修复上一个关键词页数污染下一个关键词的问题
        this.maxPage = DEFAULT_MAX_PAGE;
        this.currentPage = 0;
        this.lastApiEntities.clear();

        try {
            page.navigate(buildSearchUrl(cleanKeyword));
            // 导航完成后立即检查停止指令，避免继续等待搜索结果
            if (shouldStop()) {
                info("收到停止指令，结束当前关键词");
                return;
            }

            // 进入搜索页后不强制等待分页控件（只有 1 页或改版后无分页控件时会超时中断），
            // 而是优先等待岗位卡片挂载或检测空态
            boolean hasResult = waitForSearchResult();
            if (shouldStop()) {
                info("收到停止指令，结束当前关键词");
                return;
            }
            if (!hasResult) {
                if (checkStopCondition()) {
                    return;
                }
                info(String.format("【%s】未找到相关职位，跳过", cleanKeyword));
                return;
            }

            // 分页框不存在时默认只处理当前 1 页
            Locator paginationBox = page.locator(PAGINATION_BOX);
            if (paginationBox.count() > 0) {
                setMaxPage(paginationBox.locator("li"));
            } else {
                this.maxPage = 1;
            }

            for (int i = 0; i < maxPage; i++) {
                if (shouldStop()) {
                    info("收到停止指令，结束分页循环");
                    return;
                }
                if (reachedDailyLimit || loginInvalid) {
                    info("触发沟通上限/风控或登录失效，结束分页循环");
                    return;
                }
                currentPage = i;

                // 尝试关闭订阅弹窗
                closeSubscribePopup();
                if (shouldStop()) {
                    info("收到停止指令，结束分页循环");
                    return;
                }

                // 等待岗位卡片挂载（不要求可见，避免因遮挡造成超时）
                waitForJobCards();
                // 接口响应在卡片渲染前就已到达并被 onResponse 处理，这里不能再等 30 秒默认超时，
                // 否则每页白白卡住半分钟。lastApiEntities 为空时才短暂等一下。
                waitForSearchResponseIfNeeded();
                if (shouldStop()) {
                    info("收到停止指令，结束分页循环");
                    return;
                }

                // 每页投递前检查一次登录态/风控提示
                if (checkStopCondition()) {
                    return;
                }

                info(String.format("正在投递【%s】第【%d】页...", cleanKeyword, i + 1));
                submitJob();
                info(String.format("已处理【%s】第【%d】页岗位...", cleanKeyword, i + 1));
                if (shouldStop()) {
                    info("收到停止指令，结束分页循环");
                    return;
                }

                if (reachedDailyLimit || loginInvalid) {
                    info("触发沟通上限/风控或登录失效，结束分页循环");
                    return;
                }
                // 翻页前检查停止指令，避免暂停后仍触发翻页
                if (shouldStop()) {
                    info("收到停止指令，结束分页循环");
                    return;
                }
                // 翻页失败或已到最后一页则结束当前关键词
                boolean movedNext = goToNextPage();
                if (shouldStop()) {
                    info("收到停止指令，结束分页循环");
                    return;
                }
                if (!movedNext) {
                    break;
                }
            }
            info(String.format("【%s】关键词投递完成！", cleanKeyword));
        } catch (Exception e) {
            // 单个关键词异常不影响后续关键词
            log.error("关键词【{}】投递失败: {}", cleanKeyword, e.getMessage(), e);
        }
    }

    /**
     * 等待搜索结果：优先等待岗位卡片挂载，同时兼容空态提示与登录/风控提示
     */
    private boolean waitForSearchResult() {
        if (shouldStop()) {
            return false;
        }
        try {
            page.waitForSelector(
                    JOB_CARDS,
                    new Page.WaitForSelectorOptions()
                            .setState(WaitForSelectorState.ATTACHED)
                            .setTimeout(12000)
            );
        } catch (Exception ignored) {
            // 可能为空态或无分页控件页面，继续通过卡片数量与页面文本判断
        }
        // 等待结束后检查停止指令
        if (shouldStop()) {
            return false;
        }
        try {
            if (page.locator(JOB_CARDS).count() > 0) {
                return true;
            }
        } catch (Exception ignored) {
        }
        // 检查是否出现上限/风控/登录失效提示或空态提示
        try {
            String bodyText = page.locator("body").innerText();
            if (isDailyLimitOrRiskMessage(bodyText)) {
                applyStopCondition(bodyText);
                return false;
            }
            if (isEmptyStateText(bodyText)) {
                return false;
            }
        } catch (Exception ignored) {
        }
        // 页面可能尚未渲染完成，再短暂等待一次卡片挂载
        try {
            page.waitForSelector(
                    JOB_CARDS,
                    new Page.WaitForSelectorOptions()
                            .setState(WaitForSelectorState.ATTACHED)
                            .setTimeout(3000)
            );
            return page.locator(JOB_CARDS).count() > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void waitForJobCards() {
        if (shouldStop()) {
            return;
        }
        try {
            page.waitForSelector(
                    JOB_CARDS,
                    new Page.WaitForSelectorOptions()
                            .setState(WaitForSelectorState.ATTACHED)
                            .setTimeout(15000)
            );
        } catch (Exception ignored) {
        }
    }

    private void waitForSearchResponseIfNeeded() {
        if (shouldStop()) {
            return;
        }
        if (!lastApiEntities.isEmpty()) {
            return;
        }
        try {
            page.waitForResponse(r -> {
                try {
                    String u = r.url();
                    return u != null
                            && u.contains("com.liepin.searchfront4c.pc-search-job")
                            && !u.contains("com.liepin.searchfront4c.pc-search-job-cond-init")
                            && r.status() == 200;
                } catch (Exception ignored) {
                    return false;
                }
            }, new Page.WaitForResponseOptions().setTimeout(3000), () -> {});
        } catch (Exception ignored) {
        }
    }

    private void closeSubscribePopup() {
        try {
            Locator closeBtn = page.locator(SUBSCRIBE_CLOSE_BTN);
            if (closeBtn.count() > 0) {
                closeBtn.first().click();
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * 点击下一页并等待接口响应/页面更新。
     * 避免清空 lastApiEntities 后立刻在旧 DOM 上重复执行 submitJob。
     */
    private boolean goToNextPage() {
        try {
            // 翻页前检查停止指令
            if (shouldStop()) {
                return false;
            }
            Locator paginationBox = page.locator(PAGINATION_BOX);
            if (paginationBox.count() == 0) {
                return false;
            }
            Locator nextLi = paginationBox.locator(NEXT_PAGE);
            if (nextLi.count() == 0) {
                return false;
            }
            Locator firstNext = nextLi.first();
            String cls = firstNext.getAttribute("class");
            boolean disabled = cls != null && cls.contains("ant-pagination-disabled");
            if (disabled) {
                return false;
            }

            // 下一页接口数据到达前不要沿用上一页
            lastApiEntities.clear();
            Runnable clickNext = () -> {
                Locator btn = firstNext.locator("button.ant-pagination-item-link");
                if (btn.count() > 0) {
                    btn.first().click();
                } else {
                    firstNext.click();
                }
            };

            // 将点击下一页包裹在 waitForResponse 中，等待搜索接口返回；短暂超时兜底
            try {
                page.waitForResponse(r -> {
                    try {
                        String u = r.url();
                        return u != null
                                && u.contains("com.liepin.searchfront4c.pc-search-job")
                                && !u.contains("com.liepin.searchfront4c.pc-search-job-cond-init")
                                && r.status() == 200;
                    } catch (Exception ignored) {
                        return false;
                    }
                }, new Page.WaitForResponseOptions().setTimeout(5000), clickNext);
            } catch (Exception e) {
                log.warn("等待下一页搜索接口响应超时或失败，稍候继续: {}", e.getMessage());
            }
            // 翻页后检查停止指令
            if (shouldStop()) {
                return false;
            }

            // 再等待一小段时间让分页页码与卡片 DOM 完成刷新，防止操作上一页卡片
            // 使用分片等待，确保暂停时能及时退出
            sleepInterruptibleMillis(600);
            return !shouldStop();
        } catch (Exception e) {
            log.warn("翻页失败，结束当前关键词分页: {}", e.getMessage());
            return false;
        }
    }

    private void setMaxPage(Locator lis) {
        try {
            int count = lis.count();
            if (count >= 2) {
                String pageText = lis.nth(count - 2).textContent();
                if (pageText != null) {
                    int page = Integer.parseInt(pageText.trim());
                    if (page > 1) {
                        maxPage = page;
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * 检查页面是否出现日上限/风控/登录失效提示，并更新对应状态
     */
    private boolean checkStopCondition() {
        if (reachedDailyLimit || loginInvalid) {
            return true;
        }
        try {
            String bodyText = page.locator("body").innerText();
            if (isDailyLimitOrRiskMessage(bodyText)) {
                applyStopCondition(bodyText);
                return true;
            }
        } catch (Exception ignored) {
        }
        return reachedDailyLimit || loginInvalid;
    }

    /**
     * 根据提示文本设置停止标记
     */
    private void applyStopCondition(String text) {
        if (text == null) {
            return;
        }
        boolean loginMessage = text.contains("登录") && (text.contains("失效") || text.contains("过期")
                || text.contains("重新登录") || text.contains("未登录") || text.contains("扫码登录"));
        if (loginMessage) {
            if (!loginInvalid) {
                loginInvalid = true;
                log.warn("检测到登录态失效提示，停止投递");
                info("检测到登录状态失效，停止投递");
            }
            return;
        }
        if (!reachedDailyLimit) {
            reachedDailyLimit = true;
            log.warn("检测到日沟通上限或风控限制提示，停止投递");
            info("检测到沟通上限/风控提示，停止投递");
        }
    }

    private void submitJob() {
        // 进入卡片遍历前先检查停止指令
        if (shouldStop()) {
            info("收到停止指令，结束卡片遍历");
            return;
        }
        Locator jobCards = page.locator(JOB_CARDS);
        int count = jobCards.count();
        for (int i = 0; i < count; i++) {
            if (shouldStop()) {
                info("收到停止指令，结束卡片遍历");
                return;
            }
            if (reachedDailyLimit || loginInvalid) {
                return;
            }
            // 获取当前岗位卡片（用于后续操作与缺省展示）
            Locator currentJobCard = page.locator(JOB_CARDS).nth(i);
            // 从接口数据获取展示所需字段，若接口数据缺失则使用缺省占位，仍尝试打招呼
            String jobName = null;
            String companyName = null;
            String salary = null;
            String recruiterName = null;
            LiepinEntity apiEntity = null;
            if (i < lastApiEntities.size()) {
                apiEntity = lastApiEntities.get(i);
                jobName = safeText(apiEntity.getJobTitle());
                companyName = safeText(apiEntity.getCompName());
                salary = safeText(apiEntity.getJobSalaryText());
                recruiterName = safeText(apiEntity.getHrName());
            }
            if (recruiterName == null) recruiterName = "HR";
            if (jobName == null) jobName = "岗位";
            if (companyName == null) companyName = "公司";
            if (salary == null) salary = "";

            // 投递前执行本地强过滤（黑名单、经验、学历、行业、规模、期望薪资），未通过则跳过该卡片
            if (apiEntity != null) {
                LiepinJobFilter.FilterResult filterResult = LiepinJobFilter.filter(apiEntity, config);
                if (!filterResult.isPassed()) {
                    log.info("过滤岗位（{}），跳过: 【{}】的【{}·{}】",
                            filterResult.getReason(), companyName, jobName, salary);
                    continue;
                }
                // 接口公司名缺失时用卡片文本兜底再查一次黑名单
                if (apiEntity.getCompName() == null || apiEntity.getCompName().isBlank()) {
                    String cardText = "";
                    try { cardText = currentJobCard.innerText(); } catch (Exception ignored) {}
                    LiepinJobFilter.FilterResult textResult = LiepinJobFilter.filterCardText(cardText, config);
                    if (!textResult.isPassed()) {
                        log.info("过滤岗位（{}，卡片文本兜底），跳过: 【{}】的【{}】",
                                textResult.getReason(), companyName, jobName);
                        continue;
                    }
                }
            } else {
                // 接口数据缺失时不能直接放行，至少用卡片文本执行黑名单检查
                String cardText = "";
                try { cardText = currentJobCard.innerText(); } catch (Exception ignored) {}
                LiepinJobFilter.FilterResult textResult = LiepinJobFilter.filterCardText(cardText, config);
                if (!textResult.isPassed()) {
                    log.info("过滤岗位（{}，卡片文本兜底），跳过: 【{}】的【{}】",
                            textResult.getReason(), companyName, jobName);
                    continue;
                }
            }

            // 悬停/点击前检查停止指令
            if (shouldStop()) {
                info("收到停止指令，结束卡片遍历");
                return;
            }

            try {
                // 使用JavaScript滚动到卡片位置，更稳定
                try {
                    // 先滚动到卡片位置
                    page.evaluate("(element) => element.scrollIntoView({behavior: 'instant', block: 'center'})", currentJobCard.elementHandle());

                    // 再次确保元素在视窗中
                    page.evaluate("(element) => { const rect = element.getBoundingClientRect(); if (rect.top < 0 || rect.bottom > window.innerHeight) { element.scrollIntoView({behavior: 'instant', block: 'center'}); } }", currentJobCard.elementHandle());
                } catch (Exception scrollError) {
                    log.warn("JavaScript滚动失败，尝试页面滚动: {}", scrollError.getMessage());
                    // 备用方案：滚动页面到大概位置
                    page.evaluate("window.scrollBy(0, " + (i * 200) + ")");
                }

                // 查找HR区域 - 尝试多种可能的HR标签选择器
                Locator hrArea = null;
                String[] hrSelectors = {
                    ".recruiter-info-box",  // 根据页面源码，这是主要的HR区域类名
                    ".recruiter-info, .hr-info, .contact-info",
                    "[class*='recruiter'], [class*='hr-'], [class*='contact']",
                    ".job-card-footer, .card-footer",
                    ".job-bottom, .bottom-info"
                };

                for (String selector : hrSelectors) {
                    Locator tempHrArea = currentJobCard.locator(selector);
                    if (tempHrArea.count() > 0) {
                        hrArea = tempHrArea.first();
                        log.debug("找到HR区域，使用选择器: {}", selector);
                        break;
                    }
                }

                // 如果找不到特定的HR区域，使用整个卡片
                if (hrArea == null) {
                    log.debug("未找到特定HR区域，使用整个岗位卡片");
                    hrArea = currentJobCard;
                }

                // 鼠标悬停到HR区域，触发按钮显示
                int hoverRetries = 3;
                for (int retry = 0; retry < hoverRetries; retry++) {
                    // 每次悬停尝试前检查停止指令
                    if (shouldStop()) {
                        info("收到停止指令，结束卡片遍历");
                        return;
                    }
                    try {
                        // 检查HR区域是否可见，如果不可见则跳过悬停
                        if (!hrArea.isVisible()) {
                            log.debug("HR区域不可见，跳过悬停操作");
                            break;
                        }

                        // 直接悬停，不再进行复杂的微调
                        hrArea.hover(new Locator.HoverOptions().setTimeout(5000));
                        break;
                    } catch (Exception hoverError) {
                        log.warn("第{}次悬停失败: {}", retry + 1, hoverError.getMessage());
                        if (retry < hoverRetries - 1) {
                            // 重试前重新滚动确保元素可见
                            try {
                                page.evaluate("(element) => element.scrollIntoView({behavior: 'instant', block: 'center'})", currentJobCard.elementHandle());
                                // 使用分片等待替换 Thread.sleep，暂停时可立即退出
                                sleepInterruptibleMillis(500); // 等待滚动完成
                            } catch (Exception e) {
                                log.warn("重试前滚动失败: {}", e.getMessage());
                            }
                        }
                    }
                }
            } catch (Exception e) {
                log.error("处理岗位卡片失败: {}", e.getMessage());
                continue;
            }

            // 悬停完成后、查找操作按钮前检查停止指令
            if (shouldStop()) {
                info("收到停止指令，结束卡片遍历");
                return;
            }

            // 查找操作按钮：先精确识别“聊一聊/立即沟通”，再判断是否存在“继续聊”
            ActionButtonHolder holder = findActionButton(currentJobCard);
            if (holder == null) {
                log.debug("未找到可用的操作按钮，跳过岗位: 【{}】的【{}·{}】", companyName, jobName, salary);
                continue;
            }

            // 提取 jobId（用于去重与更新投递状态）
            Long jobIdForUpdate = null;
            if (i < lastApiEntities.size()) {
                jobIdForUpdate = lastApiEntities.get(i).getJobId();
            }
            if (jobIdForUpdate == null) {
                jobIdForUpdate = extractJobIdFromCard(currentJobCard);
            }

            // 投递前检查数据库是否已标记为已投递，已投递则直接跳过，避免重复打招呼
            if (jobIdForUpdate != null && isAlreadyDelivered(jobIdForUpdate)) {
                log.info("岗位 {} 已投递过，跳过: 【{}】的【{}·{}】", jobIdForUpdate, companyName, jobName, salary);
                continue;
            }

            if (holder.action == ActionButton.CHAT) {
                // 点击前检查停止指令，避免暂停后仍发起新沟通
                if (shouldStop()) {
                    info("收到停止指令，结束卡片遍历");
                    return;
                }
                // 点击“聊一聊”并确认结果
                boolean delivered = clickChatButtonAndVerify(holder.button, currentJobCard, jobName, companyName, salary);
                if (shouldStop()) {
                    info("收到停止指令，结束卡片遍历");
                    return;
                }
                if (reachedDailyLimit || loginInvalid) {
                    // 触发上限/风控或登录失效：立即终止当前页及后续关键词循环
                    info("触发沟通上限/风控或登录失效，终止当前页投递");
                    return;
                }
                if (delivered) {
                    addResult(companyName, jobName, salary, recruiterName);
                    markDeliveredSafely(jobIdForUpdate);
                }
            } else if (holder.action == ActionButton.CONTINUE) {
                // 如果按钮是“继续聊”，说明已有会话，视为已投递但不再发起新沟通
                markDeliveredSafely(jobIdForUpdate);
                log.debug("跳过岗位（已存在会话）: 【{}】的【{}·{}】岗位，按钮文本: '{}'", companyName, jobName, salary, holder.text);
            } else {
                log.debug("跳过岗位（按钮文本不匹配）: 【{}】的【{}·{}】岗位，按钮文本: '{}'", companyName, jobName, salary, holder.text);
            }
        }
    }

    /**
     * 查找卡片内的操作按钮。
     * 修复原逻辑：遍历所有按钮时会把 button/buttonText 覆盖成“收藏”等无关按钮，
     * 导致后续“继续聊”判断失效。这里收集所有可见按钮文本统一分类，并精确返回目标按钮。
     */
    private ActionButtonHolder findActionButton(Locator card) {
        // 优先使用更精确的选择器，最后兜底所有 button
        String[] buttonSelectors = {
                "button.ant-btn.ant-btn-primary.ant-btn-round",
                "button.ant-btn.ant-btn-round.ant-btn-primary",
                "button[class*='ant-btn'][class*='primary']",
                "button[class*='ant-btn'][class*='round']",
                "button[class*='chat'], button[class*='talk']",
                ".chat-btn, .talk-btn, .contact-btn",
                "button"
        };

        List<Locator> candidates = new ArrayList<>();
        List<String> candidateTexts = new ArrayList<>();
        for (String selector : buttonSelectors) {
            try {
                Locator tempButtons = card.locator(selector);
                int buttonCount = tempButtons.count();
                for (int j = 0; j < buttonCount; j++) {
                    Locator tempButton = tempButtons.nth(j);
                    try {
                        if (!tempButton.isVisible()) {
                            continue;
                        }
                        String text = tempButton.textContent();
                        if (text == null) {
                            continue;
                        }
                        String trimmed = text.trim();
                        if (trimmed.isEmpty()) {
                            continue;
                        }
                        // 同一卡片内按文本去重，避免同一按钮被多个选择器重复收集
                        if (candidateTexts.contains(trimmed)) {
                            continue;
                        }
                        candidates.add(tempButton);
                        candidateTexts.add(trimmed);
                    } catch (Exception ignore) {
                        log.debug("获取按钮文本失败: {}", ignore.getMessage());
                    }
                }
            } catch (Exception e) {
                log.debug("选择器 '{}' 查找失败: {}", selector, e.getMessage());
            }
        }

        ActionButton action = classifyActionButton(candidateTexts);
        if (action == ActionButton.OTHER) {
            return null;
        }
        for (int k = 0; k < candidates.size(); k++) {
            String text = candidateTexts.get(k);
            if (action == ActionButton.CHAT && isChatButtonText(text)) {
                log.debug("找到目标按钮: '{}'", text);
                return new ActionButtonHolder(candidates.get(k), action, text);
            }
            if (action == ActionButton.CONTINUE && isContinueButtonText(text)) {
                return new ActionButtonHolder(candidates.get(k), action, text);
            }
        }
        return null;
    }

    /**
     * 点击“聊一聊”按钮并确认投递结果。
     * 仅在确认聊天窗口出现或卡片按钮变为“继续聊”时才返回 true；
     * 触发日上限/风控时设置 reachedDailyLimit 并返回 false，不计入 resultList 也不标记已投递。
     */
    private boolean clickChatButtonAndVerify(Locator button, Locator currentJobCard,
                                             String jobName, String companyName, String salary) {
        try {
            // 点击前检查停止指令
            if (shouldStop()) {
                return false;
            }
            // 在点击按钮前进行鼠标微调，先向右移动2像素，再向左移动2像素
            try {
                var boundingBox = button.boundingBox();
                if (boundingBox != null) {
                    double centerX = boundingBox.x + boundingBox.width / 2;
                    double centerY = boundingBox.y + boundingBox.height / 2;

                    // 先移动到按钮中心
                    page.mouse().move(centerX, centerY);
                    sleepInterruptibleMillis(50);

                    // 向右移动2像素
                    page.mouse().move(centerX + 2, centerY);
                    sleepInterruptibleMillis(50);

                    // 向左移动2像素（回到中心再向左2像素）
                    page.mouse().move(centerX - 2, centerY);
                    sleepInterruptibleMillis(50);

                    // 回到中心位置
                    page.mouse().move(centerX, centerY);
                    sleepInterruptibleMillis(50);

                    log.debug("完成鼠标微调，准备点击按钮");
                }
            } catch (Exception moveError) {
                log.warn("鼠标微调失败，直接点击按钮: {}", moveError.getMessage());
            }

            // 真正点击前再次检查停止指令，避免暂停后仍发出点击
            if (shouldStop()) {
                return false;
            }
            button.click();

            // 点击后先快速检测是否弹出日上限/频率限制/登录失效提示
            // 使用分片等待，暂停时能及时退出
            sleepInterruptibleMillis(300);
            if (shouldStop()) {
                closeChatWindow();
                return false;
            }
            if (checkStopCondition()) {
                // 触发上限或登录失效：关闭可能出现的弹窗，绝不把岗位计入成功
                closeChatWindow();
                return false;
            }

            // 等待聊天窗口前检查停止指令
            if (shouldStop()) {
                closeChatWindow();
                return false;
            }
            // 仅在确认聊天窗口出现（CHAT_HEADER 或常见 IM 浮层选择器）
            // 或卡片按钮文本变为“继续聊”时，才认为投递成功
            boolean chatOpened = waitForChatWindow();
            if (shouldStop()) {
                closeChatWindow();
                return false;
            }
            if (!chatOpened) {
                chatOpened = cardButtonShowsContinue(currentJobCard);
            }

            // 聊天窗口打开后再次检查是否出现上限/风控提示
            if (checkStopCondition()) {
                closeChatWindow();
                return false;
            }

            if (chatOpened) {
                // 发送招呼语前检查停止指令
                if (shouldStop()) {
                    closeChatWindow();
                    return false;
                }
                // 若配置了自定义招呼语或开启了 AI 生成，则主动填入并发送
                sendCustomGreetingIfNeeded(jobName, companyName, salary);
                closeChatWindow();
                return !shouldStop();
            }

            log.warn("点击聊一聊后未确认聊天窗口出现，不计为投递成功");
            // 仍尝试关闭可能残留的浮层，避免遮挡下一张卡片
            closeChatWindow();
            return false;
        } catch (Exception e) {
            // 不再在异常 catch 中盲目认为投递成功
            log.error("点击聊一聊按钮失败: {}", e.getMessage());
            closeChatWindow();
            return false;
        }
    }

    /**
     * 在聊天窗口已打开的前提下，发送自定义/AI 招呼语。
     * 招呼语为空时不额外发送，沿用猎聘默认打招呼行为。
     */
    private void sendCustomGreetingIfNeeded(String jobName, String companyName, String salary) {
        // 发送招呼语前检查停止指令
        if (shouldStop()) {
            return;
        }
        String greeting = resolveGreetingMessage(jobName, companyName, salary);
        if (greeting == null) {
            log.debug("未配置有效招呼语，沿用猎聘默认打招呼行为: 【{}·{}】", companyName, jobName);
            return;
        }
        try {
            Locator input = page.locator(CHAT_INPUT).first();
            if (input.count() == 0) {
                log.warn("未找到聊天输入框，跳过发送自定义招呼语: 【{}·{}】", companyName, jobName);
                return;
            }
            // 点击/填写/发送前再次检查停止指令
            if (shouldStop()) {
                return;
            }
            input.click();
            input.fill(greeting);
            if (shouldStop()) {
                return;
            }
            // 优先点击发送按钮，无可用按钮时回退为 Enter 发送
            Locator sendBtn = page.locator(CHAT_SEND_BTN);
            if (sendBtn.count() > 0 && sendBtn.first().isVisible()) {
                sendBtn.first().click();
            } else {
                input.press("Enter");
            }
            // 短暂等待消息发出后再关闭聊天窗口（分片等待，暂停时能及时退出）
            sleepInterruptibleMillis(500);
            log.info("已发送自定义/AI招呼语给【{}·{}】: {}", companyName, jobName, greeting);
        } catch (Exception e) {
            log.warn("发送自定义/AI招呼语失败【{}·{}】: {}", companyName, jobName, e.getMessage());
        }
    }

    /**
     * 等待聊天窗口出现，支持 CHAT_HEADER 与常见 IM 浮层选择器兜底
     */
    private boolean waitForChatWindow() {
        // 等待聊天窗口前检查停止指令
        if (shouldStop()) {
            return false;
        }
        try {
            page.waitForSelector(CHAT_HEADER, new Page.WaitForSelectorOptions().setTimeout(3000));
            if (shouldStop()) {
                return false;
            }
            return true;
        } catch (Exception ignored) {
        }
        if (shouldStop()) {
            return false;
        }
        for (String selector : CHAT_WINDOW_SELECTORS) {
            if (shouldStop()) {
                return false;
            }
            try {
                Locator loc = page.locator(selector);
                if (loc.count() > 0 && loc.first().isVisible()) {
                    return true;
                }
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    /**
     * 判断卡片按钮文本是否已变为“继续聊/继续沟通”
     */
    private boolean cardButtonShowsContinue(Locator card) {
        try {
            Locator buttons = card.locator("button");
            int count = buttons.count();
            List<String> texts = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                try {
                    Locator b = buttons.nth(i);
                    if (!b.isVisible()) {
                        continue;
                    }
                    String text = b.textContent();
                    if (text != null && !text.trim().isEmpty()) {
                        texts.add(text.trim());
                    }
                } catch (Exception ignored) {
                }
            }
            return classifyActionButton(texts) == ActionButton.CONTINUE;
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * 关闭聊天窗口：依次尝试多种关闭选择器，最后使用 ESC 键兜底
     */
    private void closeChatWindow() {
        boolean clicked = false;
        for (String selector : CHAT_CLOSE_SELECTORS) {
            try {
                Locator close = page.locator(selector);
                if (close.count() > 0) {
                    Locator first = close.first();
                    if (first.isVisible()) {
                        first.click(new Locator.ClickOptions().setTimeout(3000));
                        clicked = true;
                        // 分片等待，避免长时间阻塞导致停止指令延迟响应
                        sleepInterruptibleMillis(300);
                        break;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        // 点击关闭后若聊天窗口仍存在，或未找到关闭按钮，则使用 ESC 键兜底
        if (!clicked || isChatWindowVisible()) {
            try {
                page.keyboard().press("Escape");
                // 分片等待，暂停时可立即退出
                sleepInterruptibleMillis(200);
            } catch (Exception e) {
                log.debug("ESC 关闭聊天窗口失败: {}", e.getMessage());
            }
        }
    }

    private boolean isChatWindowVisible() {
        try {
            Locator header = page.locator(CHAT_HEADER);
            return header.count() > 0 && header.first().isVisible();
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean isAlreadyDelivered(Long jobId) {
        if (jobId == null || liepinService == null) {
            return false;
        }
        try {
            return liepinService.isDelivered(jobId);
        } catch (Exception e) {
            log.warn("查询岗位 {} 投递状态失败: {}", jobId, e.getMessage());
            return false;
        }
    }

    private void markDeliveredSafely(Long jobId) {
        if (jobId == null || liepinService == null) {
            return;
        }
        try {
            liepinService.markDelivered(jobId);
        } catch (Exception e) {
            log.warn("标记岗位 {} 为已投递失败: {}", jobId, e.getMessage());
        }
    }

    private void addResult(String companyName, String jobName, String salary, String recruiterName) {
        resultList.add("【" + companyName + " " + jobName + " " + salary + " " + recruiterName + " " + "】");
    }

    // 从岗位卡片的 data 属性中提取 jobId（兼容 lastApiEntities 缺失场景）
    private Long extractJobIdFromCard(Locator card) {
        String chatExt = null;
        String cardExt = null;
        String scm = null;
        try {
            // 新版页面：jobId 在"聊一聊"容器的 data-tlg-ext 里（%7B%22jobId%22%3A%22...）
            Locator chatBox = card.locator("[data-tlg-elem-id='c_pc_search_job_listcard_chat_btn']");
            if (chatBox.count() > 0) {
                chatExt = chatBox.first().getAttribute("data-tlg-ext");
            }
        } catch (Exception ignored) {
        }
        try {
            cardExt = card.getAttribute("data-tlg-ext");
        } catch (Exception ignored) {
        }
        try {
            scm = card.getAttribute("data-tlg-scm");
        } catch (Exception ignored) {
        }
        return extractJobIdFromAttributes(chatExt, cardExt, scm);
    }
}
