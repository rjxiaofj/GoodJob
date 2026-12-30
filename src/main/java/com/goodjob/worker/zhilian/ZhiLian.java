// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.zhilian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.goodjob.application.entity.AiEntity;
import com.goodjob.application.entity.ZhilianJobDataEntity;
import com.goodjob.application.service.AiService;
import com.goodjob.application.service.ConfigService;
import com.goodjob.application.service.ZhilianService;
import com.goodjob.worker.utils.Job;
import com.goodjob.worker.utils.PlaywrightUtil;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 智联招聘自动投递 - Playwright 版本（对齐 Liepin / Job51 投递逻辑）
 */
@Slf4j
@Component
@Scope("prototype")
public class ZhiLian {

    private static final String HOME_URL = "https://www.zhaopin.com/sou/";
    private static final int MAX_PAGE_LIMIT = 50;
    private static final String[] CARD_SELECTORS = {
            "div.joblist-box__item", ".joblist-box__item", "[class*='joblist-box__item']"
    };
    private static final String[] APPLY_BUTTON_SELECTORS = {
            "button.collect-and-apply__btn",
            "button:has-text('立即投递')",
            "button:has-text('投递简历')",
            "a.collect-and-apply__btn"
    };
    private static final String[] DAILY_LIMIT_KEYWORDS = {
            "今日投递已达上限", "今日投递上限", "投递已达上限", "达到投递上限",
            "今日投递太多", "投递次数已达上限", "已达到今日投递上限", "达到上限", "已达上限"
    };
    private static final String[] LOGIN_INVALID_KEYWORDS = {
            "登录已失效", "登录失效", "登录已过期", "登录过期", "请重新登录", "重新登录",
            "扫码登录", "未登录", "账号登录异常", "登录状态异常"
    };
    private static final String[] GREETING_INPUT_SELECTORS = {
            "textarea[placeholder*='附言']",
            "textarea[placeholder*='招呼']",
            "textarea[placeholder*='留言']",
            "textarea[placeholder*='想说']",
            "input[placeholder*='招呼']",
            ".deliver-dialog textarea",
            ".a-job-apply-workflow textarea",
            "[role='dialog'] textarea",
            ".chat-input textarea",
            ".chat-input [contenteditable='true']"
    };

    @Setter
    private Page page;

    @Setter
    private ZhilianConfig config;

    @Setter
    private ProgressCallback progressCallback;

    @Setter
    private Supplier<Boolean> shouldStopCallback;

    /** AI 服务（可选注入，纯单元测试可直接 setter 或反射设置） */
    @Setter
    @Autowired(required = false)
    private AiService aiService;

    /** 配置服务（可选注入，用于关键词之间热刷新配置） */
    @Setter
    @Autowired(required = false)
    private ConfigService configService;

    @Getter
    private final List<Job> resultList = new ArrayList<>();

    @Getter
    private boolean isLimit = false;

    @Getter
    private boolean loginInvalid = false;

    @Getter
    private boolean lastAiRejected = false;

    private int maxPage = MAX_PAGE_LIMIT;
    /** 配置城市中文名；为空表示不限制 */
    private String allowedCityName;
    private boolean responseListenerRegistered = false;
    private Consumer<com.microsoft.playwright.Response> responseListener;
    private Page responseListenerPage;

    /** 本次任务已成功投递的岗位标识，防止同批次重复卡片或写库异常导致重复投递 */
    private final java.util.Set<String> sessionDeliveredKeys = ConcurrentHashMap.newKeySet();

    /** 从搜索接口响应补充的岗位信息（key = jobId） */
    private final Map<String, ZhilianJobDataEntity> apiJobMap = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final ZhilianService zhilianService;

    public ZhiLian(ZhilianService zhilianService) {
        this.zhilianService = zhilianService;
    }

    /**
     * 进度回调接口：保留原 3 参数形式，并提供带消息类型（info/progress/warning/error/success）的默认重载。
     */
    @FunctionalInterface
    public interface ProgressCallback {
        void accept(String message, Integer current, Integer total);

        default void accept(String type, String message, Integer current, Integer total) {
            accept(message, current, total);
        }
    }

    public boolean isReachedDailyLimit() {
        return isLimit;
    }

    /** 准备工作：完整重置运行态并解析城市中文名 */
    public void prepare() {
        log.info("智联招聘准备工作开始...");
        resultList.clear();
        isLimit = false;
        loginInvalid = false;
        lastAiRejected = false;
        allowedCityName = null;
        apiJobMap.clear();
        sessionDeliveredKeys.clear();

        if (config != null) {
            String cityName = config.getCityName();
            if (cityName != null && !cityName.trim().isEmpty()) {
                allowedCityName = normalizeCity(cityName);
            } else if (zhilianService != null && config.getCityCode() != null) {
                String code = config.getCityCode().trim();
                if (!code.isEmpty() && !"0".equals(code) && !"不限".equals(code)) {
                    try {
                        String name = zhilianService.resolveCityNameByCode(code);
                        if (name != null && !name.isBlank()) {
                            allowedCityName = normalizeCity(name);
                            config.setCityName(name);
                        }
                    } catch (Exception e) {
                        log.debug("解析智联城市名称失败: {}", e.getMessage());
                    }
                }
            }
            if (allowedCityName != null && (allowedCityName.contains("全国") || allowedCityName.equals("不限"))) {
                allowedCityName = null;
            }
        }

        registerResponseListenerOnce();
        log.info("智联招聘准备工作完成（城市过滤：{}）", allowedCityName != null ? allowedCityName : "不限");
    }

    private void registerResponseListenerOnce() {
        if (page == null || responseListenerRegistered) return;
        try {
            Consumer<com.microsoft.playwright.Response> listener = response -> {
                try {
                    if (isCandidateJsonResponse(response)) {
                        handleSearchResponse(response.url(), response.text());
                    }
                } catch (Exception ignored) {}
            };
            page.onResponse(listener);
            responseListener = listener;
            responseListenerPage = page;
            responseListenerRegistered = true;
        } catch (Exception e) {
            log.debug("注册智联响应监听失败（不影响 DOM 采集）: {}", e.getMessage());
        }
    }

    /** 仅在确认智联 JSON 响应后才允许读取 body，避免对静态资源/重定向频繁读取 */
    static boolean isCandidateJsonResponse(com.microsoft.playwright.Response response) {
        if (response == null) return false;
        String url = response.url();
        if (url == null || !url.toLowerCase(Locale.ROOT).contains("zhaopin.com")) return false;
        if (response.status() != 200) return false;
        String contentType = null;
        try {
            Map<String, String> headers = response.headers();
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    if (entry.getKey() != null && "content-type".equalsIgnoreCase(entry.getKey())) {
                        contentType = entry.getValue();
                        break;
                    }
                }
            }
        } catch (Exception ignored) {}
        return contentType == null || contentType.trim().isEmpty()
                || contentType.toLowerCase(Locale.ROOT).contains("json");
    }

    private void unregisterResponseListener() {
        if (responseListenerRegistered && responseListenerPage != null && responseListener != null) {
            try {
                responseListenerPage.offResponse(responseListener);
            } catch (Exception e) {
                log.debug("移除智联响应监听异常: {}", e.getMessage());
            }
        }
        responseListener = null;
        responseListenerPage = null;
        responseListenerRegistered = false;
    }

    /** 从搜索网络响应中尽力提取岗位详情字段，用于补充卡片未展示的 HR/行业/规模 */
    void handleSearchResponse(String url, String body) {
        if (url == null || body == null) return;
        String lowerUrl = url.toLowerCase(Locale.ROOT);
        String trimmed = body.trim();
        if (!lowerUrl.contains("zhaopin.com") || (!trimmed.startsWith("{") && !trimmed.startsWith("["))) return;
        try {
            JsonNode root = objectMapper.readTree(trimmed);
            List<JsonNode> items = new ArrayList<>();
            collectJobArrayNodes(root, items, 0);
            for (JsonNode node : items) {
                ZhilianJobDataEntity entity = entityFromJson(node);
                if (entity != null && entity.getJobId() != null && !entity.getJobId().isEmpty()) {
                    apiJobMap.putIfAbsent(entity.getJobId(), entity);
                }
            }
        } catch (Exception ignored) {
            // 非岗位 JSON 静默忽略
        }
    }

    private void collectJobArrayNodes(JsonNode node, List<JsonNode> out, int depth) {
        if (node == null || depth > 6 || out.size() > 500) return;
        if (node.isArray()) {
            for (JsonNode child : node) {
                if (child != null && child.isObject() && looksLikeJobNode(child)) {
                    out.add(child);
                } else {
                    collectJobArrayNodes(child, out, depth + 1);
                }
            }
            return;
        }
        if (node.isObject()) {
            node.forEach(child -> collectJobArrayNodes(child, out, depth + 1));
        }
    }

    private boolean looksLikeJobNode(JsonNode node) {
        return node.hasNonNull("jobNumber") || node.hasNonNull("number") || node.hasNonNull("jobId")
                || (node.hasNonNull("positionName") && (node.hasNonNull("companyName") || node.hasNonNull("company")) )
                || (node.hasNonNull("jobName") && node.hasNonNull("companyName"));
    }

    private ZhilianJobDataEntity entityFromJson(JsonNode node) {
        ZhilianJobDataEntity e = new ZhilianJobDataEntity();
        e.setJobId(firstJsonText(node, "jobNumber", "number", "jobId", "positionId"));
        e.setJobTitle(firstJsonText(node, "jobName", "positionName", "jobTitle", "title", "name"));
        e.setSalary(firstJsonText(node, "salary60", "salaryDesc", "salary", "salaryText"));
        e.setLocation(firstJsonText(node, "cityName", "workCity", "jobArea", "location"));
        e.setExperience(firstJsonText(node, "workingExp", "experience", "workExp", "jobExpReq"));
        e.setDegree(firstJsonText(node, "education", "degree", "eduLevel", "jobEduReq"));
        e.setCompanyName(firstJsonText(node, "companyName", "compName"));
        JsonNode company = node.get("company");
        if (e.getCompanyName() == null && company != null && company.isObject()) {
            e.setCompanyName(firstJsonText(company, "name", "companyName"));
        }
        e.setIndustry(firstJsonText(node, "industryName", "industry", "companyIndustry"));
        e.setCompanyScale(firstJsonText(node, "companySize", "companyScale", "scale", "staffScale"));
        JsonNode staff = node.get("staff");
        if (staff != null && staff.isObject()) {
            e.setHrName(firstJsonText(staff, "name", "nickName", "staffName"));
            e.setHrTitle(firstJsonText(staff, "position", "title", "jobTitle"));
        }
        if (e.getHrName() == null) e.setHrName(firstJsonText(node, "hrName", "recruiterName", "staffName"));
        if (e.getHrTitle() == null) e.setHrTitle(firstJsonText(node, "hrTitle", "recruiterTitle", "hrPosition"));
        String link = firstJsonText(node, "positionURL", "jobHref", "jobUrl", "url");
        e.setJobLink(link);
        return e;
    }

    private static String firstJsonText(JsonNode node, String... fields) {
        if (node == null) return null;
        for (String field : fields) {
            JsonNode value = node.get(field);
            if (value != null && !value.isNull()) {
                String text = value.asText();
                if (text != null && !text.isBlank()) return text.trim();
            }
        }
        return null;
    }

    /** 执行投递任务，返回真实投递成功的岗位数量 */
    public int execute() {
        log.info("智联招聘投递任务开始...");
        long startTime = System.currentTimeMillis();
        try {
            if (config == null || config.getKeywords() == null || config.getKeywords().isEmpty()) {
                log.warn("智联关键词为空，任务结束");
                sendProgress("info", "未配置智联搜索关键词，任务结束", null, null);
                return resultList.size();
            }
            for (String keyword : config.getKeywords()) {
                String clean = cleanKeyword(keyword);
                if (clean.isEmpty()) continue;
                if (shouldStop()) {
                    sendProgress("info", "用户取消投递", null, null);
                    break;
                }
                if (isLimit || loginInvalid) break;
                refreshConfigIfAvailable();
                deliverByKeyword(clean, buildBaseUrl(1));
            }

            long duration = System.currentTimeMillis() - startTime;
            if (loginInvalid) {
                String msg = String.format("智联招聘登录状态已失效，任务提前停止（本次已投递%d个岗位）", resultList.size());
                log.warn(msg);
                sendProgress("error", msg, null, null);
            } else if (isLimit) {
                String msg = String.format("智联招聘今日投递已达上限，任务提前停止（本次已投递%d个岗位）", resultList.size());
                log.warn(msg);
                sendProgress("warning", msg, null, null);
            } else if (shouldStop()) {
                sendProgress("info", String.format("任务已停止，本次共投递%d个岗位", resultList.size()), null, null);
            } else {
                String message = String.format("智联招聘投递完成，共投递%d个岗位，用时%s",
                        resultList.size(), formatDuration(duration));
                log.info(message);
                sendProgress("info", message, null, null);
            }
            for (Job job : resultList) {
                log.info("新投递岗位: {}", job);
            }
        } catch (Exception e) {
            log.error("智联招聘投递过程出现异常", e);
            sendProgress("error", "智联投递出现异常: " + e.getMessage(), null, null);
        } finally {
            unregisterResponseListener();
        }
        return resultList.size();
    }

    private void refreshConfigIfAvailable() {
        if (configService == null) return;
        try {
            ZhilianConfig latest = configService.getZhilianConfig();
            if (latest != null) {
                config = latest;
                String cityName = latest.getCityName();
                if (cityName != null && !cityName.trim().isEmpty()) {
                    String normalized = normalizeCity(cityName);
                    if (!normalized.isEmpty() && !normalized.equals("0")
                            && !normalized.contains("全国") && !normalized.contains("不限")) {
                        allowedCityName = normalized;
                        return;
                    }
                }
                // 城市被清空或改为全国/不限时，同步清除旧的城市过滤条件
                allowedCityName = null;
            }
        } catch (Exception e) {
            log.debug("刷新智联配置失败，继续使用当前配置: {}", e.getMessage());
        }
    }

    private void deliverByKeyword(String keyword, String baseUrl) {
        if (isLimit || loginInvalid || shouldStop()) return;
        try {
            log.info("开始投递关键词: {}", keyword);
            sendProgress("info", "正在搜索关键词: " + keyword, null, null);
            if (page == null) return;

            page.navigate(baseUrl);
            if (sleepInterruptible(1) || shouldStop()) return;
            if (checkStopCondition()) return;

            try {
                Locator keywordInput = findKeywordInput();
                if (keywordInput != null) {
                    keywordInput.fill("");
                    keywordInput.fill(keyword);
                    try {
                        keywordInput.press("Enter");
                    } catch (Exception e) {
                        page.keyboard().press("Enter");
                    }
                    if (sleepInterruptible(1) || shouldStop()) return;
                } else {
                    log.warn("未找到搜索输入框，改用 URL 参数搜索关键词: {}", keyword);
                    page.navigate(buildSearchUrl(keyword));
                    if (sleepInterruptible(2) || shouldStop()) return;
                }
            } catch (Exception e) {
                log.warn("搜索框输入关键词失败，改用 URL 参数搜索: {}", e.getMessage());
                try {
                    page.navigate(buildSearchUrl(keyword));
                    if (sleepInterruptible(2) || shouldStop()) return;
                } catch (Exception navEx) {
                    log.warn("URL 搜索兜底也失败: {}", navEx.getMessage());
                    return;
                }
            }

            if (checkStopCondition()) return;
            waitForJobCards();

            int pageNum = 1;
            while (pageNum <= maxPage) {
                if (shouldStop() || isLimit || loginInvalid) return;
                log.info("开始投递【{}】关键词，第【{}】页...", keyword, pageNum);
                sendProgress("progress", String.format("正在投递第%d页", pageNum), pageNum, maxPage);

                if (!deliverCurrentPage(keyword)) break;
                if (shouldStop() || isLimit || loginInvalid) return;
                if (sleepMillisInterruptible(1500)) return;
                if (checkStopCondition()) return;
                if (isNextDisabled()) {
                    log.info("下一页按钮不可点击，结束翻页");
                    break;
                }
                if (!clickNextPage()) break;
                if (sleepInterruptible(2) || shouldStop()) return;
                pageNum++;
            }
            log.info("关键词【{}】投递完成", keyword);
        } catch (Exception e) {
            // 单个关键词异常不影响后续关键词
            log.error("投递关键词【{}】时出现异常: {}", keyword, e.getMessage(), e);
        }
    }

    private void waitForJobCards() {
        for (String selector : CARD_SELECTORS) {
            try {
                page.waitForSelector(selector, new Page.WaitForSelectorOptions().setTimeout(8000));
                return;
            } catch (Exception ignored) {}
        }
    }

    /** 投递当前页面岗位；返回 false 表示停止当前关键词循环 */
    boolean deliverCurrentPage(String keyword) {
        try {
            Locator cards = findCardsLocator();
            if (cards == null) return false;
            int count = cards.count();
            log.info("检测到当前页岗位数量: {}", count);
            if (count == 0) return true;

            for (int i = 0; i < count; i++) {
                if (shouldStop()) {
                    sendProgress("info", "用户取消投递", null, null);
                    return false;
                }
                if (checkStopCondition()) return false;

                Locator card = cards.nth(i);
                ZhilianJobDataEntity entity = extractJobFromCard(card);
                if (entity == null) continue;
                String cardText = safeCardText(card);

                // 页面按钮已显示已投递/已申请 -> 直接跳过，不重复投递
                Locator applyBtn = findApplyButton(card);
                if (isCardAlreadyApplied(card, applyBtn)) {
                    log.info("岗位页面显示已投递/已申请，跳过：{} | {}", entity.getCompanyName(), entity.getJobTitle());
                    continue;
                }

                // 本次会话已投递或库内已投递 -> 跳过
                if (sessionDeliveredKeys.contains(jobKey(entity)) || isDeliveredInDb(entity)) {
                    log.info("岗位库内已投递，跳过：{} | {}", entity.getCompanyName(), entity.getJobTitle());
                    continue;
                }

                // 先入库保存快照（不存在时），便于后续状态标记同步到分析页
                ensureJobSaved(entity);

                // 本地强过滤 + 卡片文本黑名单兜底
                ZhilianJobFilter.FilterResult filterResult = ZhilianJobFilter.filter(entity, config);
                if (filterResult.passed()) {
                    filterResult = ZhilianJobFilter.filterCardText(cardText, config);
                }
                if (!filterResult.passed()) {
                    log.info("岗位被本地过滤拦截（{}）：{} | {} | {}",
                            filterResult.getCategory(), entity.getCompanyName(), entity.getJobTitle(), filterResult.getReason());
                    markFiltered(entity);
                    sendProgress("info", "已过滤岗位：" + safe(entity.getJobTitle()) + "（" + filterResult.getReason() + "）", null, null);
                    continue;
                }

                if (applyBtn == null || applyBtn.count() == 0) {
                    log.info("岗位【{}】未找到立即投递按钮，跳过", entity.getJobTitle());
                    continue;
                }

                // 投递前解析招呼语；AI 明确返回 false 时不点击投递并标记已过滤
                String jobContextDesc = firstNonBlank(safeGetText(card, ".jobinfo__desc", ".jobinfo__detail"), cardText);
                GreetingDecision decision = resolveGreetingDecision(
                        entity.getJobTitle(), entity.getCompanyName(), entity.getSalary(), jobContextDesc);
                if (decision.skip()) {
                    log.info("AI判断岗位不匹配，跳过投递并标记已过滤：{} | {}", entity.getCompanyName(), entity.getJobTitle());
                    markFiltered(entity);
                    sendProgress("info", "AI判断不匹配，跳过岗位：" + safe(entity.getJobTitle()), null, null);
                    continue;
                }
                if (shouldStop() || checkStopCondition()) return false;

                if (!clickAndConfirmDelivery(card, applyBtn, entity)) {
                    if (isLimit || loginInvalid || shouldStop()) return false;
                    // 单次投递失败已在方法内标记失败，继续下一个岗位
                    continue;
                }
                sendGreetingIfPossible(decision.message());
                closeDeliveryDialogs();

                if (checkStopCondition()) {
                    // 触发上限/登录失效时绝不算作本次投递成功
                    return false;
                }
                markDelivered(entity);
                sessionDeliveredKeys.add(jobKey(entity));
                resultList.add(toResultJob(entity));
                log.info("投递成功：{} | {} | {}", entity.getCompanyName(), entity.getJobTitle(), entity.getSalary());
                sendProgress("info", String.format("已投递：%s - %s（累计%d个）",
                        safe(entity.getCompanyName()), safe(entity.getJobTitle()), resultList.size()), null, null);
                if (sleepMillisInterruptible(500)) return false;
            }
            return true;
        } catch (Exception e) {
            log.error("投递当前页面失败: {}", e.getMessage(), e);
            return !isLimit && !loginInvalid;
        }
    }

    private boolean clickAndConfirmDelivery(Locator card, Locator applyBtn, ZhilianJobDataEntity entity) {
        Consumer<Page> closer = newPage -> {
            try {
                if (newPage != null && newPage.opener() == page) {
                    try {
                        newPage.waitForLoadState();
                    } catch (Exception ignored) {}
                    try {
                        newPage.close();
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}
        };
        try {
            try {
                card.scrollIntoViewIfNeeded();
            } catch (Exception ignored) {}
            if (page != null && page.context() != null) page.context().onPage(closer);
            try {
                applyBtn.first().click();
            } finally {
                try {
                    if (page != null && page.context() != null) page.context().offPage(closer);
                } catch (Exception ignored) {}
            }
            sleepMillisInterruptible(800);
            if (shouldStop() || isLimit || loginInvalid) return false;
            return true;
        } catch (Exception clickEx) {
            log.warn("投递点击异常：{} | {}，原因：{}", entity.getCompanyName(), entity.getJobTitle(), clickEx.getMessage());
            markFailed(entity);
            closeDeliveryDialogs();
            return false;
        }
    }

    // ==================== 卡片采集 ====================

    private Locator findCardsLocator() {
        for (String selector : CARD_SELECTORS) {
            try {
                Locator loc = page.locator(selector);
                if (loc != null && loc.count() > 0) return loc;
            } catch (Exception ignored) {}
        }
        return null;
    }

    private ZhilianJobDataEntity extractJobFromCard(Locator card) {
        try {
            ZhilianJobDataEntity e = new ZhilianJobDataEntity();
            e.setJobTitle(safeGetText(card, "a.jobinfo__name", ".jobinfo__name", "[class*='jobinfo__name']", ".positioninfo__name"));
            String jobLink = safeGetAttr(card, "href", "a.jobinfo__name", ".jobinfo__name", "a[class*='jobinfo']");
            if (jobLink != null && jobLink.startsWith("/")) jobLink = "https://www.zhaopin.com" + jobLink;
            e.setJobLink(jobLink);
            e.setSalary(safeGetText(card, "p.jobinfo__salary", ".jobinfo__salary", "[class*='jobinfo__salary']"));
            e.setCompanyName(safeGetText(card, "div.companyinfo__name", ".companyinfo__name", "[class*='companyinfo__name']"));

            String experience = "";
            String degree = "";
            String location = safeGetText(card, "div.jobinfo__other-info-item:first-child", ".jobinfo__other-info-item");
            List<String> otherTexts = new ArrayList<>();
            try {
                Locator items = card.locator(".jobinfo__other-info-item, [class*='jobinfo__other-info-item']");
                int n = Math.min(items.count(), 8);
                for (int k = 0; k < n; k++) {
                    String t = items.nth(k).textContent();
                    if (t != null && !t.trim().isEmpty()) otherTexts.add(t.trim());
                }
            } catch (Exception ignored) {}
            if (location.isEmpty() && !otherTexts.isEmpty()) location = otherTexts.get(0);
            for (String t : otherTexts) {
                if (isDegreeText(t) && degree.isEmpty()) degree = t;
                else if (isExperienceText(t) && experience.isEmpty()) experience = t;
            }
            if (experience.isEmpty()) {
                experience = safeGetText(card, "div.jobinfo__other-info-item:nth-child(2)");
                if (isDegreeText(experience)) experience = "";
            }
            if (degree.isEmpty()) {
                degree = safeGetText(card, "div.jobinfo__other-info-item:nth-child(3)");
                if (!isDegreeText(degree)) degree = "";
            }
            e.setLocation(location.trim());
            e.setExperience(experience.trim());
            e.setDegree(degree.trim());

            // 公司行业与规模标签
            String industry = "";
            String scale = "";
            for (String sel : new String[]{".companyinfo__tag", ".companyinfo__tag-list span", "[class*='companyinfo__tag']"}) {
                try {
                    Locator tags = card.locator(sel);
                    int n = Math.min(tags.count(), 8);
                    for (int k = 0; k < n; k++) {
                        String t = tags.nth(k).textContent();
                        if (t == null || t.trim().isEmpty()) continue;
                        t = t.trim();
                        if (t.matches(".*\\d+\\s*[-~～]?\\s*\\d*\\s*人.*") || t.contains("人以上") || t.contains("人以下")) {
                            if (scale.isEmpty()) scale = t;
                        } else if (industry.isEmpty() && !t.equals(e.getCompanyName())) {
                            industry = t;
                        }
                    }
                    if (!industry.isEmpty() || !scale.isEmpty()) break;
                } catch (Exception ignored) {}
            }
            e.setIndustry(industry);
            e.setCompanyScale(scale);

            // HR 姓名与职位
            String hrName = safeGetText(card, ".hrinfo__name", "[class*='hrinfo__name']", ".recruiter__name");
            String hrTitle = safeGetText(card, ".hrinfo__position", ".hrinfo__title", "[class*='hrinfo__title']");
            if (hrName.isEmpty()) {
                String hrRaw = safeGetText(card, ".jobinfo__hr", ".companyinfo__hr", "[class*='hrinfo']", ".jobinfo__recruiter");
                if (!hrRaw.isEmpty()) {
                    String[] parts = hrRaw.split("[·•|｜\\-—/]");
                    hrName = parts[0].trim();
                    if (parts.length > 1) hrTitle = parts[1].trim();
                }
            }
            e.setHrName(hrName);
            e.setHrTitle(hrTitle);

            String jobId = extractJobIdFromLink(jobLink);
            if (jobId == null || jobId.isEmpty()) {
                for (String attr : new String[]{"data-jobid", "data-job-id", "jobid", "data-positionid", "data-number"}) {
                    try {
                        String v = card.getAttribute(attr);
                        if (v != null && !v.isBlank()) {
                            jobId = v.trim();
                            break;
                        }
                    } catch (Exception ignored) {}
                }
            }
            e.setJobId(jobId);
            e.setDeliveryStatus("未投递");

            // 网络响应数据补齐缺失字段
            ZhilianJobDataEntity fromApi = jobId != null ? apiJobMap.get(jobId) : null;
            if (fromApi != null) {
                e.setJobTitle(firstNonBlank(e.getJobTitle(), fromApi.getJobTitle()));
                e.setSalary(firstNonBlank(e.getSalary(), fromApi.getSalary()));
                e.setLocation(firstNonBlank(e.getLocation(), fromApi.getLocation()));
                e.setExperience(firstNonBlank(e.getExperience(), fromApi.getExperience()));
                e.setDegree(firstNonBlank(e.getDegree(), fromApi.getDegree()));
                e.setCompanyName(firstNonBlank(e.getCompanyName(), fromApi.getCompanyName()));
                e.setIndustry(firstNonBlank(e.getIndustry(), fromApi.getIndustry()));
                e.setCompanyScale(firstNonBlank(e.getCompanyScale(), fromApi.getCompanyScale()));
                e.setHrName(firstNonBlank(e.getHrName(), fromApi.getHrName()));
                e.setHrTitle(firstNonBlank(e.getHrTitle(), fromApi.getHrTitle()));
            }

            if ((e.getJobTitle() == null || e.getJobTitle().isBlank()) && e.getJobId() == null) return null;
            return e;
        } catch (Exception ex) {
            log.warn("解析智联岗位卡片失败: {}", ex.getMessage());
            return null;
        }
    }

    private static boolean isDegreeText(String t) {
        if (t == null) return false;
        String s = t.trim();
        return s.contains("学历") || s.contains("本科") || s.contains("大专") || s.contains("专科")
                || s.contains("硕士") || s.contains("博士") || s.contains("高中") || s.contains("中专");
    }

    private static boolean isExperienceText(String t) {
        if (t == null) return false;
        String s = t.trim();
        return s.contains("经验") || s.contains("应届") || s.contains("实习")
                || s.matches(".*\\d+\\s*[-~～至到]?\\s*\\d*\\s*年.*");
    }

    // ==================== 状态标记与查重 ====================

    private boolean isDeliveredInDb(ZhilianJobDataEntity e) {
        if (zhilianService == null) return false;
        try {
            if (e.getJobId() != null && !e.getJobId().isEmpty() && zhilianService.isDeliveredByJobId(e.getJobId())) {
                return true;
            }
            return zhilianService.isDeliveredByTitleAndCompany(e.getJobTitle(), e.getCompanyName());
        } catch (Exception ex) {
            log.debug("查询已投递状态异常: {}", ex.getMessage());
            return false;
        }
    }

    private void ensureJobSaved(ZhilianJobDataEntity e) {
        if (zhilianService == null) return;
        try {
            boolean exists;
            if (e.getJobId() != null && !e.getJobId().isEmpty()) {
                exists = zhilianService.existsByJobId(e.getJobId());
            } else {
                exists = zhilianService.existsByTitleAndCompany(e.getJobTitle(), e.getCompanyName());
            }
            if (!exists) zhilianService.insertJob(e);
        } catch (Exception ex) {
            log.warn("保存智联岗位快照失败: {}", ex.getMessage());
        }
    }

    private void markDelivered(ZhilianJobDataEntity e) {
        if (zhilianService == null) return;
        try {
            if (e.getJobId() != null && !e.getJobId().isEmpty()) {
                zhilianService.markDeliveredByJobId(e.getJobId());
            } else {
                zhilianService.markDeliveredByTitleAndCompany(e.getJobTitle(), e.getCompanyName());
            }
        } catch (Exception ex) {
            log.warn("标记智联已投递失败: {}", ex.getMessage());
        }
    }

    private void markFiltered(ZhilianJobDataEntity e) {
        if (zhilianService == null) return;
        try {
            if (e.getJobId() != null && !e.getJobId().isEmpty()) {
                zhilianService.markFilteredByJobId(e.getJobId());
            } else {
                zhilianService.markFilteredByTitleAndCompany(e.getJobTitle(), e.getCompanyName());
            }
        } catch (Exception ex) {
            log.warn("标记智联已过滤失败: {}", ex.getMessage());
        }
    }

    private void markFailed(ZhilianJobDataEntity e) {
        if (zhilianService == null) return;
        try {
            if (e.getJobId() != null && !e.getJobId().isEmpty()) {
                zhilianService.markFailedByJobId(e.getJobId());
            } else {
                zhilianService.markFailedByTitleAndCompany(e.getJobTitle(), e.getCompanyName());
            }
        } catch (Exception ex) {
            log.warn("标记智联投递失败状态异常: {}", ex.getMessage());
        }
    }

    private static String jobKey(ZhilianJobDataEntity e) {
        if (e.getJobId() != null && !e.getJobId().trim().isEmpty()) return "id:" + e.getJobId().trim();
        return "tc:" + safe(e.getJobTitle()).trim() + "|" + safe(e.getCompanyName()).trim();
    }

    private static Job toResultJob(ZhilianJobDataEntity e) {
        Job job = new Job();
        job.setJobName(e.getJobTitle());
        job.setSalary(e.getSalary());
        job.setCompanyName(e.getCompanyName());
        job.setJobArea(e.getLocation());
        job.setHref(e.getJobLink());
        job.setRecruiter(e.getHrName());
        job.setJobInfo(String.join("·", nonBlank(e.getExperience()), nonBlank(e.getDegree())));
        job.setCompanyTag(firstNonBlank(e.getIndustry(), e.getCompanyScale()));
        job.setCompanyInfo(firstNonBlank(e.getCompanyScale(), e.getIndustry()));
        return job;
    }

    private static String nonBlank(String s) {
        return s == null ? "" : s;
    }

    // ==================== 上限与登录态检测 ====================

    /** 检查页面是否出现日投递上限/风控提示，触发时立即置位并推送 warning */
    boolean checkIsLimit() {
        if (isLimit) return true;
        try {
            if (page == null) return false;
            String[] selectors = {
                    "//div[@class='a-job-apply-workflow']",
                    ".a-job-apply-workflow",
                    ".deliver-dialog",
                    ".el-message",
                    ".el-message-box",
                    ".ant-message",
                    "[role='alert']"
            };
            for (String sel : selectors) {
                try {
                    Locator loc = page.locator(sel);
                    int n = Math.min(loc.count(), 5);
                    for (int i = 0; i < n; i++) {
                        String text = loc.nth(i).textContent();
                        if (isDailyLimitMessage(text)) {
                            isLimit = true;
                            log.warn("今日智联投递已达上限！提示：{}", text);
                            sendProgress("warning", "智联招聘今日投递已达上限，任务即将停止", null, null);
                            return true;
                        }
                    }
                } catch (Exception ignored) {}
            }
            String body = page.locator("body").innerText();
            if (isDailyLimitMessage(body)) {
                isLimit = true;
                log.warn("页面检测到今日投递上限提示，任务即将停止");
                sendProgress("warning", "智联招聘今日投递已达上限，任务即将停止", null, null);
                return true;
            }
        } catch (Exception ignored) {}
        return isLimit;
    }

    /** 检查是否跳转登录页/扫码页或出现登录失效提示，触发时立即置位并推送 error */
    boolean checkLoginInvalid() {
        if (loginInvalid) return true;
        try {
            if (page == null) return false;
            String url = page.url();
            if (isLoginUrl(url)) {
                loginInvalid = true;
                log.warn("页面已跳转至智联登录页（{}），停止投递", url);
                sendProgress("error", "智联招聘登录状态已失效，请重新登录后再启动任务", null, null);
                return true;
            }
            String[] selectors = {
                    "a.home-header__c-no-login",
                    ".login-dialog",
                    ".login-modal",
                    "iframe[src*='passport.zhaopin.com']",
                    ".el-message",
                    ".el-message-box",
                    "[role='alert']"
            };
            for (String sel : selectors) {
                try {
                    Locator loc = page.locator(sel);
                    int n = Math.min(loc.count(), 5);
                    for (int i = 0; i < n; i++) {
                        Locator item = loc.nth(i);
                        String text = item.textContent();
                        if (sel.equals("a.home-header__c-no-login") && text != null && text.contains("登录")) {
                            loginInvalid = true;
                        } else if (isLoginInvalidMessage(text)) {
                            loginInvalid = true;
                        }
                        if (loginInvalid) {
                            log.warn("检测到智联登录失效提示：{}", text);
                            sendProgress("error", "智联招聘登录状态已失效，请重新登录后再启动任务", null, null);
                            return true;
                        }
                    }
                } catch (Exception ignored) {}
            }
            String body = page.locator("body").innerText();
            if (isLoginInvalidMessage(body)) {
                loginInvalid = true;
                sendProgress("error", "智联招聘登录状态已失效，请重新登录后再启动任务", null, null);
                return true;
            }
        } catch (Exception ignored) {}
        return loginInvalid;
    }

    private boolean checkStopCondition() {
        if (isLimit || loginInvalid) return true;
        if (checkIsLimit()) return true;
        return checkLoginInvalid();
    }

    static boolean isLoginUrl(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(Locale.ROOT);
        return u.contains("passport.zhaopin.com") || u.contains("/login") || u.contains("login.zhaopin");
    }

    static boolean isDailyLimitMessage(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        for (String kw : DAILY_LIMIT_KEYWORDS) {
            if (text.contains(kw)) return true;
        }
        return text.contains("频繁") && text.contains("投递");
    }

    static boolean isDailyLimitOrRiskMessage(String text) {
        if (isDailyLimitMessage(text)) return true;
        return text != null && (text.contains("频率过快") || text.contains("访问频繁") || text.contains("操作过于频繁"));
    }

    static boolean isLoginInvalidMessage(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        for (String kw : LOGIN_INVALID_KEYWORDS) {
            if (text.contains(kw)) return true;
        }
        return false;
    }

    static boolean isAlreadyAppliedText(String text) {
        return text != null && (text.contains("已投递") || text.contains("已申请"));
    }

    private Locator findApplyButton(Locator card) {
        for (String sel : APPLY_BUTTON_SELECTORS) {
            try {
                Locator loc = card.locator(sel);
                if (loc != null && loc.count() > 0) return loc;
            } catch (Exception ignored) {}
        }
        return null;
    }

    private boolean isCardAlreadyApplied(Locator card, Locator applyBtn) {
        try {
            if (applyBtn != null && applyBtn.count() > 0) {
                String t = applyBtn.first().textContent();
                if (isAlreadyAppliedText(t)) return true;
            }
        } catch (Exception ignored) {}
        try {
            Locator applied = card.locator("button:has-text('已投递'), button:has-text('已申请'), a:has-text('已投递'), a:has-text('已申请')");
            if (applied.count() > 0) return true;
        } catch (Exception ignored) {}
        return false;
    }

    // ==================== 招呼语与 AI 生成 ====================

    /** AI 招呼语决策结果：skip=true 表示 AI 判断不匹配，本次不投递 */
    public record GreetingDecision(boolean skip, String message) {
        public static GreetingDecision skipDecision() {
            return new GreetingDecision(true, null);
        }

        public static GreetingDecision of(String message) {
            return new GreetingDecision(false, message);
        }
    }

    /** 解析招呼语：开启 AI 时结合岗位/公司/描述与 sayHi 生成；AI 返回 false 时返回 null 并置 lastAiRejected */
    public String resolveGreetingMessage(String jobName, String companyName, String salary) {
        return resolveGreetingDecision(jobName, companyName, salary, null).message();
    }

    public String resolveGreetingMessage(String jobName, String companyName, String salary, String jobDescription) {
        return resolveGreetingDecision(jobName, companyName, salary, jobDescription).message();
    }

    public String resolveGreetingMessage(String jobContext) {
        return resolveGreetingDecision(jobContext, null, null, jobContext).message();
    }

    public GreetingDecision resolveGreetingDecision(String jobName, String companyName, String salary, String jobDescription) {
        lastAiRejected = false;
        String baseSayHi = sanitizeGreeting(config == null ? null : config.getSayHi());
        boolean enableAI = config != null && Boolean.TRUE.equals(config.getEnableAI());
        if (!enableAI || aiService == null) {
            return GreetingDecision.of(baseSayHi);
        }
        try {
            AiEntity aiConfig = aiService.getAiConfig();
            String introduce = aiConfig == null ? null : aiConfig.getIntroduce();
            if (introduce == null || introduce.isBlank()) {
                return GreetingDecision.of(baseSayHi);
            }
            String prompt = buildGreetingPrompt(introduce.trim(), jobName, companyName, salary, jobDescription, baseSayHi);
            String rawResult = aiService.sendRequest(prompt);
            if (isAiRejectResponse(rawResult)) {
                lastAiRejected = true;
                return GreetingDecision.skipDecision();
            }
            String generated = sanitizeGreeting(rawResult);
            if (generated != null && !looksLikeApiPayload(generated)) {
                return GreetingDecision.of(generated);
            }
            log.warn("AI生成的招呼语为空或无效，降级使用自定义招呼语");
            return GreetingDecision.of(baseSayHi);
        } catch (Exception e) {
            log.warn("AI生成招呼语异常，降级使用自定义招呼语: {}", e.getMessage());
            return GreetingDecision.of(baseSayHi);
        }
    }

    static boolean isAiRejectResponse(String result) {
        return result != null && result.trim().matches("(?i)^[*`'\"\\s]*false[*`'\"\\s。.!！]*$");
    }

    private static boolean looksLikeApiPayload(String text) {
        if (text == null) return false;
        String t = text.trim();
        return t.startsWith("{") && (t.contains("\"choices\"") || t.contains("\"content\"") || t.contains("\"output\""));
    }

    static String sanitizeGreeting(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        while (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\""))
                || (s.startsWith("'") && s.endsWith("'"))
                || (s.startsWith("\u201C") && s.endsWith("\u201D")))) {
            s = s.substring(1, s.length() - 1).trim();
        }
        s = s.replaceAll("\\s+", " ").trim();
        return s.isEmpty() ? null : s;
    }

    private String buildGreetingPrompt(String introduce, String jobName, String companyName,
                                       String salary, String jobDescription, String reference) {
        StringBuilder sb = new StringBuilder();
        sb.append("请根据以下信息生成一段简洁友好的中文求职打招呼语（求职附言），不超过80字，只输出招呼语正文，不要添加解释或引号。\n");
        sb.append("如果该岗位与求职者技能明显不匹配或不适合投递，请只输出 false。\n");
        sb.append("个人技能介绍：").append(introduce).append("\n");
        sb.append("目标岗位：").append(jobName == null ? "" : jobName).append("\n");
        sb.append("目标公司：").append(companyName == null ? "" : companyName).append("\n");
        if (salary != null && !salary.isBlank()) {
            sb.append("薪资范围：").append(salary.trim()).append("\n");
        }
        if (jobDescription != null && !jobDescription.isBlank()) {
            String desc = jobDescription.replaceAll("\\s+", " ").trim();
            if (desc.length() > 1500) desc = desc.substring(0, 1500);
            sb.append("岗位/公司描述：").append(desc).append("\n");
        }
        if (reference != null && !reference.isBlank()) {
            sb.append("参考招呼语：").append(reference).append("\n");
        }
        return sb.toString();
    }

    /** 投递成功后尽力在弹窗/聊天输入框发送招呼语；找不到入口时优雅跳过 */
    private void sendGreetingIfPossible(String greeting) {
        if (greeting == null || greeting.isBlank() || shouldStop()) return;
        try {
            if (sendGreetingOnPage(page, greeting)) return;
            List<Page> pages = page.context().pages();
            for (Page candidate : pages) {
                if (candidate != page && sendGreetingOnPage(candidate, greeting)) return;
            }
            log.debug("未找到招呼语/求职附言输入框，沿用智联默认投递结果");
        } catch (Exception e) {
            log.debug("发送自定义招呼语失败（不影响投递结果）: {}", e.getMessage());
        }
    }

    private boolean sendGreetingOnPage(Page targetPage, String greeting) {
        if (targetPage == null) return false;
        for (String sel : GREETING_INPUT_SELECTORS) {
            try {
                Locator inputs = targetPage.locator(sel);
                int n = Math.min(inputs.count(), 3);
                for (int i = 0; i < n; i++) {
                    Locator input = inputs.nth(i);
                    try {
                        if (!input.isVisible()) continue;
                    } catch (Exception ignored) {}
                    if (greeting != null && !greeting.isBlank()) {
                        if (!fillGreetingInput(input, greeting)) continue;
                        if (!clickGreetingSendButton(targetPage, input)) return false;
                        sleepMillisInterruptible(400);
                    }
                    return true;
                }
            } catch (Exception ignored) {}
        }
        return false;
    }

    private boolean fillGreetingInput(Locator input, String message) {
        try {
            Object tagObj = input.evaluate("el => (el.tagName || '').toLowerCase()");
            String tag = tagObj instanceof String ? (String) tagObj : "";
            if ("textarea".equals(tag) || "input".equals(tag)) {
                input.fill(message);
            } else {
                input.evaluate("(el, msg) => { el.innerText = msg; el.dispatchEvent(new Event('input', { bubbles: true })); }", message);
            }
            return true;
        } catch (Exception e) {
            try {
                input.fill(message);
                return true;
            } catch (Exception ex) {
                return false;
            }
        }
    }

    private boolean clickGreetingSendButton(Page targetPage, Locator input) {
        String[] sendSelectors = {
                "button:has-text('发送')", "button:has-text('确定')", "button:has-text('确认投递')",
                ".chat-input button:has-text('发送')", "[role='dialog'] button:has-text('确定')"
        };
        for (String sel : sendSelectors) {
            try {
                Locator btns = targetPage.locator(sel);
                int n = Math.min(btns.count(), 5);
                for (int i = 0; i < n; i++) {
                    Locator btn = btns.nth(i);
                    try {
                        if (btn.isVisible() && btn.isEnabled()) {
                            btn.click();
                            return true;
                        }
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}
        }
        try {
            input.press("Enter");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void closeDeliveryDialogs() {
        try {
            String[] closeSelectors = {
                    "img[title='close-icon']", ".deliver-dialog .close", ".deliver-dialog button:has-text('关闭')",
                    "[role='dialog'] button:has-text('关闭')", ".a-job-apply-workflow .close"
            };
            for (String sel : closeSelectors) {
                Locator loc = page.locator(sel);
                if (loc.count() > 0) {
                    try {
                        loc.first().click(new Locator.ClickOptions().setTimeout(1500));
                        sleepMillisInterruptible(300);
                        return;
                    } catch (Exception ignored) {}
                }
            }
        } catch (Exception ignored) {}
    }

    // ==================== 导航与分页 ====================

    public String buildBaseUrl(int pageNum) {
        String cityCode = config != null ? config.getCityCode() : null;
        if (cityCode == null || cityCode.trim().isEmpty() || "不限".equals(cityCode.trim())) cityCode = "0";
        int p = pageNum <= 0 ? 1 : pageNum;
        StringBuilder url = new StringBuilder(HOME_URL);
        url.append("jl").append(cityCode.trim()).append("/p").append(p);
        String salary = config != null ? config.getSalary() : null;
        if (salary != null && !salary.trim().isEmpty() && !"0".equals(salary.trim()) && !"不限".equals(salary.trim())) {
            url.append("?sl=").append(URLEncoder.encode(salary.trim(), StandardCharsets.UTF_8));
        }
        return url.toString();
    }

    public String buildSearchUrl(String keyword) {
        String base = buildBaseUrl(1);
        String clean = cleanKeyword(keyword);
        if (clean.isEmpty()) return base;
        return base + (base.contains("?") ? "&" : "?") + "kw="
                + URLEncoder.encode(clean, StandardCharsets.UTF_8);
    }

    static String cleanKeyword(String keyword) {
        if (keyword == null) return "";
        String s = keyword.trim();
        while (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\""))
                || (s.startsWith("\u201C") && s.endsWith("\u201D")) || (s.startsWith("'") && s.endsWith("'")))) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    public static String extractJobIdFromLink(String link) {
        if (link == null || link.trim().isEmpty()) return null;
        try {
            String clean = link.split("[?#]")[0];
            Matcher m1 = Pattern.compile("jobdetail/([^/?#]+?)(?:\\.htm(?:l)?)?$", Pattern.CASE_INSENSITIVE).matcher(clean);
            if (m1.find()) return m1.group(1);
            Matcher m2 = Pattern.compile("[?&](?:jobId|job_id|jobNumber|number)=([^&#]+)", Pattern.CASE_INSENSITIVE).matcher(link);
            if (m2.find()) return m2.group(1);
            Matcher m3 = Pattern.compile("/(\\d{5,})\\.htm(?:l)?$").matcher(clean);
            if (m3.find()) return m3.group(1);
        } catch (Exception ignored) {}
        return null;
    }

    private Locator findKeywordInput() {
        String[] candidates = new String[]{
                "input[placeholder*='职位']",
                "input[placeholder*='搜索']",
                "input[placeholder*='公司']",
                "input[name='kw']",
                "input[class*='search']",
                "input[type='text']"
        };
        for (String sel : candidates) {
            try {
                Locator lc = page.locator(sel);
                if (lc != null && lc.count() > 0) return lc.first();
            } catch (Exception ignored) {}
        }
        return null;
    }

    private boolean isNextDisabled() {
        try {
            Locator nextBtn = findNextButton();
            if (nextBtn == null || nextBtn.count() == 0) return true;
            String cls = nextBtn.first().getAttribute("class");
            String disabledAttr = nextBtn.first().getAttribute("disabled");
            if (cls != null && (cls.contains("soupager__btn--disable") || cls.contains("disabled") || cls.contains("disable"))) {
                return true;
            }
            return disabledAttr != null;
        } catch (Exception e) {
            return true;
        }
    }

    private boolean clickNextPage() {
        try {
            Locator nextBtn = findNextButton();
            if (nextBtn == null || nextBtn.count() == 0) return false;
            try {
                nextBtn.first().scrollIntoViewIfNeeded();
            } catch (Exception ignored) {}
            nextBtn.first().click();
            return true;
        } catch (Exception e) {
            log.debug("点击下一页失败，结束翻页: {}", e.getMessage());
            return false;
        }
    }

    private Locator findNextButton() {
        String[] selectors = {
                "a.soupager__btn:has-text(\"下一页\")",
                "a:has-text(\"下一页\")",
                "button:has-text(\"下一页\")"
        };
        for (String sel : selectors) {
            try {
                Locator loc = page.locator(sel);
                if (loc != null && loc.count() > 0) return loc;
            } catch (Exception ignored) {}
        }
        return null;
    }

    private String safeGetText(Locator parent, String... selectors) {
        if (parent == null || selectors == null) return "";
        for (String sel : selectors) {
            try {
                Locator element = parent.locator(sel);
                if (element != null && element.count() > 0) {
                    String text = element.first().textContent();
                    if (text != null && !text.trim().isEmpty()) return text.trim();
                }
            } catch (Exception ignored) {}
        }
        return "";
    }

    private String safeGetAttr(Locator parent, String attr, String... selectors) {
        if (parent == null || selectors == null) return null;
        for (String sel : selectors) {
            try {
                Locator element = parent.locator(sel);
                if (element != null && element.count() > 0) {
                    String value = element.first().getAttribute(attr);
                    if (value != null && !value.isBlank()) return value.trim();
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    private String safeCardText(Locator card) {
        try {
            String text = card.innerText();
            if (text == null) return "";
            return text.length() > 3000 ? text.substring(0, 3000) : text;
        } catch (Exception e) {
            return "";
        }
    }

    private String formatDuration(long millis) {
        long seconds = millis / 1000;
        long minutes = seconds / 60;
        long hours = minutes / 60;
        if (hours > 0) return String.format("%d小时%d分钟", hours, minutes % 60);
        if (minutes > 0) return String.format("%d分钟%d秒", minutes, seconds % 60);
        return String.format("%d秒", seconds);
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.trim().isEmpty() ? a.trim() : b;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String normalizeCity(String city) {
        if (city == null) return "";
        String s = city.trim().replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        if (s.length() > 1 && s.endsWith("市")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private void sendProgress(String type, String message, Integer current, Integer total) {
        if (progressCallback == null) return;
        try {
            progressCallback.accept(type, message, current, total);
        } catch (Exception e) {
            log.debug("推送智联进度回调异常: {}", e.getMessage());
        }
    }

    private boolean shouldStop() {
        return shouldStopCallback != null && Boolean.TRUE.equals(shouldStopCallback.get());
    }

    private boolean sleepInterruptible(int seconds) {
        return PlaywrightUtil.sleepInterruptible(seconds, this::shouldStop);
    }

    private boolean sleepMillisInterruptible(long millis) {
        return PlaywrightUtil.sleepMillisInterruptible(millis, this::shouldStop);
    }
}
