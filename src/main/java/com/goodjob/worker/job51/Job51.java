// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.job51;

import com.goodjob.application.entity.AiEntity;
import com.goodjob.application.service.AiService;
import com.goodjob.application.service.ConfigService;
import com.goodjob.application.service.Job51Service;
import com.goodjob.worker.utils.JobUtils;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.WaitForSelectorState;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 前程无忧自动投递简历 - Playwright版本
 */
@Slf4j
@Component
@Scope("prototype")
@RequiredArgsConstructor
public class Job51 {

    // 显式setter，避免对 Lombok 的依赖导致编译问题
    @Setter
    private Page page;

    @Setter
    private Job51Config config;

    @Setter
    private ProgressCallback progressCallback;

    @Setter
    private Supplier<Boolean> shouldStopCallback;

    private final List<String> resultList = new ArrayList<>();
    private final Job51Service job51Service;

    /** AI 服务（可选注入：纯单元测试直接 new Job51(...) 时不依赖 Spring 容器） */
    @Setter
    @Autowired(required = false)
    private AiService aiService;

    /** 配置服务（可选注入，用于未显式设置 config 时兜底读取最新配置） */
    @Setter
    @Autowired(required = false)
    private ConfigService configService;

    private boolean networkHooked = false;
    private boolean reachedDailyLimit = false;
    private final java.util.Set<String> processedRequestIds = new java.util.HashSet<>();
    @Getter
    private int currentPageNum = 0;
    // 当前页从JSON拦截到的jobId列表
    private final java.util.List<Long> currentPageJobIds = new java.util.ArrayList<>();
    // 当前页从搜索接口 JSON 解析出的岗位元数据列表（用于本地强过滤，顺序与页面卡片一致）
    private final java.util.List<Job51JobFilter.Job51JobSnapshot> currentPageJobs = new java.util.ArrayList<>();

    private static final int DEFAULT_MAX_PAGE = 50;
    private static final String BASE_URL = "https://we.51job.com/pc/search?";
    /** 51job 日投递上限相关提示文案关键词 */
    private static final String[] DAILY_LIMIT_KEYWORDS = new String[]{
            "今日投递太多", "您今日投递太多", "休息一下明天再来", "达到上限", "次数过多",
            "投递已达上限", "今日投递上限"
    };

    /** 求职附言/给HR留言/打招呼/自我介绍输入框选择器（按优先级排列） */
    private static final String[] GREETING_INPUT_SELECTORS = new String[]{
            ".el-dialog textarea",
            "textarea[placeholder*='留言']",
            "textarea[placeholder*='附言']",
            "textarea[placeholder*='打招呼']",
            "textarea[placeholder*='介绍']",
            "textarea[placeholder*='求职']",
            "textarea[placeholder*='自我']"
    };

    /** 快捷沟通/聊一聊入口输入框选择器 */
    private static final String[] CHAT_INPUT_SELECTORS = new String[]{
            "textarea[placeholder*='聊天']",
            "textarea[placeholder*='消息']",
            "textarea[placeholder*='输入']",
            ".chat-input textarea",
            ".chat-window textarea",
            ".el-dialog textarea[placeholder*='聊']",
            "[contenteditable='true'][data-placeholder*='聊']",
            "[contenteditable='true'][data-placeholder*='消息']"
    };

    /** 求职附言弹窗提交按钮选择器（按优先级排列） */
    private static final String[] GREETING_SUBMIT_SELECTORS = new String[]{
            ".el-dialog__footer button:has-text('确定')",
            ".el-dialog__footer button:has-text('确认')",
            ".el-dialog__footer button:has-text('提交')",
            ".el-dialog__footer button:has-text('发送')",
            ".el-dialog__footer button:has-text('投递')",
            ".el-dialog button:has-text('确定')",
            ".el-dialog button:has-text('确认')",
            ".el-dialog button:has-text('提交')",
            ".el-dialog button:has-text('发送')",
            ".el-dialog button:has-text('投递')",
            ".el-message-box__btns button:has-text('确定')"
    };

    /**
     * 进度回调接口
     */
    @FunctionalInterface
    public interface ProgressCallback {
        void accept(String message, Integer current, Integer total);
    }

    /**
     * 准备工作：完整重置所有投递状态，避免上一次任务残留影响本次执行
     */
    public void prepare() {
        resultList.clear();
        reachedDailyLimit = false;
        processedRequestIds.clear();
        synchronized (currentPageJobIds) {
            currentPageJobIds.clear();
        }
        synchronized (currentPageJobs) {
            currentPageJobs.clear();
        }
        currentPageNum = 0;
    }

    /**
     * 执行投递任务
     * @return 投递数量
     */
    public int execute() {
        long startTime = System.currentTimeMillis();

        try {
            // 检查配置是否有效
            if (config == null) {
                log.error("[51job] 配置为空，无法执行投递任务");
                sendProgress("配置为空，无法执行投递任务", null, null);
                return 0;
            }
            
            if (config.getKeywords() == null || config.getKeywords().isEmpty()) {
                log.warn("[51job] 关键词列表为空，无法执行投递任务");
                sendProgress("关键词列表为空，请先配置搜索关键词", null, null);
                return 0;
            }
            
            // 遍历所有关键词进行投递
            for (String keyword : config.getKeywords()) {
                if (shouldStop()) {
                    sendProgress("用户取消投递", null, null);
                    break;
                }
                // 任一关键词触发日投递上限后，立即终止整个任务，不再继续后续关键词
                if (reachedDailyLimit) {
                    break;
                }
                // 过滤空白关键词
                if (keyword == null || keyword.trim().isEmpty()) {
                    continue;
                }

                String searchUrl = buildSearchUrl(keyword);
                if (searchUrl == null || searchUrl.isEmpty()) {
                    continue;
                }
                // 切换关键词前清空上一关键词残留的当前页 jobId 缓存
                clearCurrentPageJobIds();
                deliverByKeyword(keyword.trim(), searchUrl);
                if (reachedDailyLimit) {
                    break;
                }
            }

            long duration = System.currentTimeMillis() - startTime;
            String message = String.format("51job投递完成，共投递%d个简历，用时%s",
                resultList.size(), formatDuration(duration));
            sendProgress(message, null, null);

        } catch (Exception e) {
            log.error("51job投递过程出现异常", e);
            sendProgress("投递出现异常: " + e.getMessage(), null, null);
        }

        return resultList.size();
    }

    /**
     * 按关键词投递
     */
    private void deliverByKeyword(String keyword, String searchUrl) {
        try {
            // 收敛日志：不输出关键词级日志，仅保留页级摘要
            // 进入新关键词前清空当前页 jobId 缓存，避免上一关键词的数据串入
            clearCurrentPageJobIds();

            // 在跳转前监听 51job 搜索接口，抓取 JSON 并保存到数据库 + 打印诊断日志
            if (!networkHooked) {
                try {
                    page.onResponse(r -> {
                        try {
                            String url = r.url();
                            if (url != null && url.contains("/api/job/search-pc") && "GET".equalsIgnoreCase(r.request().method())) {
                                int status = 0;
                                try { status = r.status(); } catch (Throwable ignored) {}
                                String text = null;
                                try { text = r.text(); } catch (Throwable ignored) {}
                                int len = text == null ? 0 : text.length();
                                // 基于 URL 的 requestId 做去重，避免重复解析
                                String requestId = null;
                                try {
                                    java.net.URI u = new java.net.URI(url);
                                    String q = u.getQuery();
                                    if (q != null) {
                                        for (String part : q.split("&")) {
                                            int i = part.indexOf('=');
                                            if (i > 0 && "requestId".equals(part.substring(0, i))) {
                                                requestId = java.net.URLDecoder.decode(part.substring(i + 1), java.nio.charset.StandardCharsets.UTF_8);
                                                break;
                                            }
                                        }
                                    }
                                } catch (Exception ignored) {}
                                if (requestId != null && !requestId.isBlank() && processedRequestIds.contains(requestId)) {
                                    return;
                                }
                                if (text != null) {
                                    // 根据 Content-Type 粗判是否为 JSON
                                    boolean isJson = false;
                                    try {
                                        java.util.Map<String, String> headers = r.headers();
                                        if (headers != null) {
                                            String ct = headers.getOrDefault("content-type", headers.get("Content-Type"));
                                            if (ct != null && ct.toLowerCase().contains("json")) isJson = true;
                                        }
                                    } catch (Throwable ignored) {}
                                    if (isJson) {
                                        // 解析并保存到数据库
                                        job51Service.parseAndPersistJob51SearchJson(text);
                                        // 📋 提取当前页的jobId列表并缓存
                                        List<Long> jobIds = extractJobIdsFromJson(text);
                                        if (jobIds != null && !jobIds.isEmpty()) {
                                            synchronized (currentPageJobIds) {
                                                currentPageJobIds.clear();
                                                currentPageJobIds.addAll(jobIds);
                                            }
                                        }
                                        // 📋 同步解析当前页岗位元数据（标题/公司/薪资/经验/学历/行业/规模/HR），供本地强过滤使用
                                        List<Job51JobFilter.Job51JobSnapshot> snapshots = extractJobSnapshotsFromJson(text);
                                        if (snapshots != null && !snapshots.isEmpty()) {
                                            synchronized (currentPageJobs) {
                                                currentPageJobs.clear();
                                                currentPageJobs.addAll(snapshots);
                                            }
                                        }
                                        if (requestId != null && !requestId.isBlank()) processedRequestIds.add(requestId);
                                    } // 非JSON静默跳过
                                }
                            }
                        } catch (Throwable e) {
                            // 静默错误
                        }
                    });
                    networkHooked = true;
                } catch (Throwable e) {
                    // 静默错误
                }
            }

            // 导航到搜索页面
            page.navigate(searchUrl);
            sleepInterruptibleMillis(1000L);
            // 导航后立即检查停止指令，避免继续执行后续页面操作
            if (shouldStop()) {
                sendProgress("用户取消投递", null, null);
                return;
            }

            // 检查是否需要登录
            if (checkNeedLogin()) {
                sendProgress("需要重新登录，跳过关键词: " + keyword, null, null);
                return;
            }

            // 点击排序选项（选择第一个排序方式）
            try {
                Locator sortOptions = page.locator("div.ss");
                if (sortOptions.count() > 0) {
                    sortOptions.first().click();
                    sleepInterruptibleMillis(1000L);
                    if (shouldStop()) {
                        sendProgress("用户取消投递", null, null);
                        return;
                    }
                }
            } catch (Exception e) { /* 静默 */ }

            // 遍历页面投递
            for (int pageNum = 1; pageNum <= DEFAULT_MAX_PAGE; pageNum++) {
                if (shouldStop()) {
                    sendProgress("用户取消投递", null, null);
                    return;
                }

                sendProgress(String.format("正在投递第%d页", pageNum), pageNum, DEFAULT_MAX_PAGE);
                currentPageNum = pageNum;

                // 翻页前清空上一页的 jobId 缓存，避免上一页 jobId 串到下一页
                clearCurrentPageJobIds();

                // 翻页前检查停止指令
                if (shouldStop()) {
                    sendProgress("用户取消投递", null, null);
                    return;
                }

                // 跳转到指定页码
                if (pageNum > 1 && !jumpToPage(pageNum)) {
                    break;
                }

                // 翻页后检查停止指令
                if (shouldStop()) {
                    sendProgress("用户取消投递", null, null);
                    return;
                }

                sleepInterruptibleMillis(2000L);
                // 等待页面刷新期间可能收到停止指令，立即退出
                if (shouldStop()) {
                    sendProgress("用户取消投递", null, null);
                    return;
                }

                // 检查是否出现访问验证
                if (checkAccessVerification()) {
                    sendProgress("出现访问验证，停止投递", null, null);
                    return;
                }

                // 检测“无职位”文案，提前结束当前关键词
                try {
                    if (detectNoJobs51job()) {
                        sendProgress("该关键词暂无职位，提前结束", null, null);
                        break;
                    }
                } catch (Exception ignored) {}

                // 投递当前页面的所有职位
                deliverCurrentPage();
                if (reachedDailyLimit) break;
                if (shouldStop()) {
                    sendProgress("用户取消投递", null, null);
                    return;
                }

                sleepInterruptibleMillis(3000L);
                if (shouldStop()) {
                    sendProgress("用户取消投递", null, null);
                    return;
                }
            }

            // 关键词完成不输出日志
        } catch (Exception e) {
            // 记录错误并上报前端，但单个关键词异常不中断后续关键词
            log.error("[51job] 关键词 [{}] 投递异常: {}", keyword, e.getMessage(), e);
            sendProgress("关键词 [" + keyword + "] 投递异常: " + e.getMessage(), null, null);
        }
    }

    /**
     * 投递当前页面的所有职位
     * <p>
     * 修复点：
     * 1) 勾选岗位前等待职位列表渲染完成，并跳过已禁用/已申请状态的复选框；
     * 2) 勾选时只收集岗位信息，不提前写入 resultList，避免计数虚高；
     * 3) 点击批量投递且未触发日上限后，按成功弹窗解析出的 successNum 写入 resultList 与标记已投递。
     */
    private void deliverCurrentPage() {
        try {
            sleepInterruptibleMillis(1000L);
            if (shouldStop()) {
                return;
            }

            // 等待职位列表渲染完成（兼容多种复选框/列表项结构）
            try {
                page.waitForSelector("div.ick, span.ick, .joblist-item",
                        new Page.WaitForSelectorOptions()
                                .setState(WaitForSelectorState.VISIBLE)
                                .setTimeout(10000));
            } catch (Exception e) {
                log.debug("[51job] 等待职位列表渲染超时: {}", e.getMessage());
            }

            // 查找所有职位的checkbox
            Locator checkboxes = page.locator("div.ick, span.ick");
            int jobCount = checkboxes.count();
            if (jobCount == 0) {
                return;
            }

            // 查找职位名称和公司名称
            Locator titles = page.locator("[class*='jname text-cut']");
            Locator companies = page.locator("[class*='cname text-cut']");

            // 本页勾选的岗位信息列表（暂不写入 resultList）
            List<String> selectedJobInfos = new ArrayList<>();
            // 本页实际勾选岗位的 jobId 列表，用于精确标记已投递
            List<Long> selectedJobIds = new ArrayList<>();
            // 当前生效配置，用于本地强过滤
            Job51Config effectiveConfig = resolveEffectiveConfig();
            // 复制当前页接口元数据快照，避免遍历期间被网络回调并发修改
            List<Job51JobFilter.Job51JobSnapshot> pageSnapshots;
            synchronized (currentPageJobs) {
                pageSnapshots = new ArrayList<>(currentPageJobs);
            }
            int filteredCount = 0;

            // 选中当前页所有可投递职位（先过滤，未通过筛选的岗位不勾选）
            for (int i = 0; i < jobCount; i++) {
                if (shouldStop()) {
                    return;
                }

                try {
                    Locator checkbox = checkboxes.nth(i);
                    // 跳过已禁用/已申请/已选中的复选框
                    if (isCheckboxDisabledOrApplied(checkbox)) {
                        log.debug("[51job] 跳过已禁用或已申请岗位 index={}", i);
                        continue;
                    }

                    // 卡片 DOM 上的标题与公司名：既用于结果记录，也用于接口元数据缺失时的黑名单兜底
                    String domTitle = i < titles.count() ? titles.nth(i).textContent() : null;
                    String domCompany = i < companies.count() ? companies.nth(i).textContent() : null;

                    // 优先使用搜索接口元数据；元数据缺失时用 DOM 标题与公司名兜底
                    Job51JobFilter.Job51JobSnapshot snapshot = null;
                    if (i < pageSnapshots.size() && pageSnapshots.get(i) != null) {
                        Job51JobFilter.Job51JobSnapshot meta = pageSnapshots.get(i);
                        snapshot = new Job51JobFilter.Job51JobSnapshot();
                        snapshot.setJobId(meta.getJobId());
                        snapshot.setJobTitle(firstNonBlank(meta.getJobTitle(), domTitle));
                        snapshot.setCompanyName(firstNonBlank(meta.getCompanyName(), domCompany));
                        snapshot.setSalaryText(meta.getSalaryText());
                        snapshot.setExperience(meta.getExperience());
                        snapshot.setDegree(meta.getDegree());
                        snapshot.setIndustry(meta.getIndustry());
                        snapshot.setCompanySize(meta.getCompanySize());
                        snapshot.setHrName(meta.getHrName());
                        snapshot.setHrTitle(meta.getHrTitle());
                        snapshot.setJobArea(meta.getJobArea());
                    } else {
                        snapshot = new Job51JobFilter.Job51JobSnapshot();
                        snapshot.setJobTitle(domTitle);
                        snapshot.setCompanyName(domCompany);
                    }

                    // 本地强过滤：黑名单 / 经验 / 学历 / 行业 / 规模 / 期望薪资
                    Job51JobFilter.FilterResult filterResult = Job51JobFilter.filter(snapshot, effectiveConfig);
                    if (!filterResult.isPassed()) {
                        filteredCount++;
                        log.info("[51job] 跳过不符合筛选条件的岗位：{} | {}，原因：{}",
                                nullToEmpty(snapshot.getCompanyName()),
                                nullToEmpty(snapshot.getJobTitle()),
                                filterResult.getReason());
                        continue;
                    }

                    // 使用JavaScript点击，避免元素被遮挡
                    checkbox.evaluate("el => el.click()");

                    String title = isBlank(domTitle)
                            ? (isBlank(snapshot.getJobTitle()) ? "未知职位" : snapshot.getJobTitle())
                            : domTitle;
                    String company = isBlank(domCompany)
                            ? (isBlank(snapshot.getCompanyName()) ? "未知公司" : snapshot.getCompanyName())
                            : domCompany;
                    selectedJobInfos.add(company + " | " + title);
                    if (snapshot.getJobId() != null) {
                        selectedJobIds.add(snapshot.getJobId());
                    }
                } catch (Exception e) {
                    // 单个岗位勾选失败不影响其他岗位
                    log.debug("[51job] 勾选岗位失败 index={}: {}", i, e.getMessage());
                }
            }

            // 记录本页过滤数量与剩余可投递数量
            if (filteredCount > 0) {
                log.info("[51job] 本页共过滤 {} 个不符合条件的岗位，剩余可投递 {} 个",
                        filteredCount, selectedJobInfos.size());
            }

            // 勾选循环结束后再次检查停止指令
            if (shouldStop()) {
                return;
            }

            if (selectedJobInfos.isEmpty()) {
                // 本页全部被过滤（或均不可投递）时直接跳过批量投递按钮点击
                log.info("[51job] 当前页没有可勾选的岗位（可能全部被筛选条件过滤）");
                return;
            }

            sleepInterruptibleMillis(1000L);
            if (shouldStop()) {
                return;
            }

            // 滚动到页面顶部
            page.evaluate("window.scrollTo(0, 0)");
            sleepInterruptibleMillis(1000L);
            if (shouldStop()) {
                return;
            }

            // 点击批量投递按钮
            boolean clicked = clickBatchDeliverButton();
            if (!clicked || reachedDailyLimit || shouldStop()) {
                return;
            }

            sleepInterruptibleMillis(3000L);
            if (shouldStop()) {
                return;
            }

            // 解析本次投递使用的招呼语/求职附言（支持 AI 生成与固定招呼语降级）
            String jobContext = selectedJobInfos.isEmpty() ? null : String.join("\n", selectedJobInfos);
            String greeting = resolveGreetingMessage(jobContext);
            boolean greetingHandled = false;
            if (shouldStop()) {
                return;
            }
            if (greeting != null) {
                // 批量投递后、处理成功/确认弹窗前，尝试在附言弹窗或快捷沟通入口填入招呼语
                greetingHandled = tryFillGreetingOrCoverLetter(greeting);
            } else {
                log.debug("[51job] 未配置有效招呼语，跳过附言/快捷沟通填写，继续正常投递流程");
            }
            if (shouldStop()) {
                return;
            }

            // 处理投递成功弹窗，返回解析到的成功数量（-1 表示未找到/未解析到成功弹窗）
            int successNum = handleDeliverySuccessDialog();
            if (shouldStop()) {
                return;
            }

            // 触发日上限时不再计数
            if (reachedDailyLimit) {
                return;
            }

            // 处理单独投递申请弹窗
            handleSeparateDeliveryDialog();
            if (shouldStop()) {
                return;
            }

            // 关闭成功/确认弹窗后若才出现快捷沟通入口，且此前未填写过招呼语，再尝试一次
            if (greeting != null && !greetingHandled) {
                tryFillGreetingOrCoverLetter(greeting);
            }
            if (shouldStop()) {
                return;
            }

            // 计算本次实际成功投递数量：优先使用弹窗解析结果，无弹窗时按已勾选数量兜底
            int deliveredCount;
            if (successNum >= 0) {
                deliveredCount = Math.min(successNum, selectedJobInfos.size());
            } else {
                deliveredCount = selectedJobInfos.size();
            }

            if (deliveredCount <= 0) {
                log.info("[51job] 本页未解析到成功投递数量，不写入投递结果");
                return;
            }

            // 仅把实际成功投递的岗位写入结果列表
            resultList.addAll(selectedJobInfos.subList(0, deliveredCount));

            // 标记数据库中本页已投递岗位
            if (job51Service != null) {
                try {
                    List<Long> deliveredIds = new ArrayList<>(selectedJobIds);
                    // 接口未提供 jobId 时回退到当前页缓存的 jobId 列表
                    if (deliveredIds.isEmpty()) {
                        synchronized (currentPageJobIds) {
                            deliveredIds.addAll(currentPageJobIds);
                        }
                    }
                    if (!deliveredIds.isEmpty()) {
                        int markCount = Math.min(deliveredCount, deliveredIds.size());
                        List<Long> toMark = new ArrayList<>(deliveredIds.subList(0, markCount));
                        job51Service.markDeliveredBatch(toMark);
                        log.info("[51job] 标记已投递 {} 个职位", toMark.size());
                    } else {
                        log.warn("[51job] 当前页没有缓存的jobId，无法标记投递状态");
                    }
                } catch (Exception e) {
                    log.warn("[51job] 标记投递状态失败: {}", e.getMessage());
                }
            }
        } catch (Exception e) {
            log.error("投递当前页面失败", e);
        }
    }

    /**
     * 判断复选框是否处于已禁用/已申请/已选中状态
     */
    private boolean isCheckboxDisabledOrApplied(Locator checkbox) {
        try {
            Object result = checkbox.evaluate(
                    "el => {\n" +
                    "  const cls = (el.className && el.className.toString()) || '';\n" +
                    "  if (/disabled|checked|active|applied|selected/i.test(cls)) return true;\n" +
                    "  if (el.getAttribute && (el.getAttribute('disabled') !== null || el.getAttribute('aria-disabled') === 'true')) return true;\n" +
                    "  let node = el;\n" +
                    "  for (let i = 0; i < 4 && node; i++) {\n" +
                    "    const c = (node.className && node.className.toString()) || '';\n" +
                    "    if (/disabled|applied|delivered/i.test(c)) return true;\n" +
                    "    const t = (node.innerText || '');\n" +
                    "    if (t.includes('已申请') || t.includes('已投递')) return true;\n" +
                    "    node = node.parentElement;\n" +
                    "  }\n" +
                    "  return false;\n" +
                    "}");
            return Boolean.TRUE.equals(result);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 点击批量投递按钮
     * <p>
     * 优先按语义文本匹配，找不到时再回退到 div.tabs_in button.p_but。
     *
     * @return true 表示已点击且未检测到日上限；false 表示未点击或触发日上限
     */
    private boolean clickBatchDeliverButton() {
        int retryCount = 0;

        while (retryCount < 5) {
            try {
                if (shouldStop()) {
                    return false;
                }

                boolean clicked = false;
                // 1) 优先按语义文本匹配批量投递按钮
                String[] semanticSelectors = new String[]{
                        "button:has-text('申请职位')",
                        "button:has-text('批量申请')",
                        "div.tabs_in button.p_but:has-text('申请')"
                };
                for (String selector : semanticSelectors) {
                    if (clickFirstVisibleEnabled(page.locator(selector))) {
                        clicked = true;
                        break;
                    }
                }

                // 2) 兜底：div.tabs_in 下的 p_but 按钮（多个取第 2 个，只有一个取第 1 个）
                if (!clicked) {
                    Locator buttons = page.locator("div.tabs_in button.p_but");
                    int count = buttons.count();
                    if (count > 0) {
                        int index = count > 1 ? 1 : 0;
                        Locator target = buttons.nth(index);
                        try {
                            target.click();
                            clicked = true;
                        } catch (Exception clickEx) {
                            target.click(new Locator.ClickOptions().setForce(true).setTimeout(2000));
                            clicked = true;
                        }
                    }
                }

                if (!clicked) {
                    log.warn("[51job] 未找到可点击的批量投递按钮");
                    return false;
                }

                // 🚨 点击后立即检测“日投递上限”提示（短暂出现，需快速多次检测）
                for (int i = 0; i < 10; i++) {
                    // 每200ms检测一次日投递上限，同时响应停止指令
                    if (!sleepInterruptibleMillis(200L)) {
                        return false;
                    }
                    if (shouldStop()) {
                        return false;
                    }
                    if (detectDailyLimitToast51job()) {
                        reachedDailyLimit = true;
                        log.warn("点击投递按钮后，检测到 51job 日投递上限提示，停止投递");
                        sendProgress("检测到日投递上限，任务已停止", null, null);
                        return false;
                    }
                }
                return true;
            } catch (Exception e) {
                retryCount++;
                log.debug("[51job] 点击批量投递按钮失败，第{}次重试: {}", retryCount, e.getMessage());
                sleepInterruptibleMillis(1000L);
            }
        }
        return false;
    }

    /**
     * 在给定定位器中点击第一个可见且未禁用的按钮
     */
    private boolean clickFirstVisibleEnabled(Locator locator) {
        try {
            int count = locator.count();
            for (int i = 0; i < count; i++) {
                Locator item = locator.nth(i);
                try {
                    if (!item.isVisible()) continue;
                    if (isLocatorDisabled(item)) continue;
                    item.click(new Locator.ClickOptions().setTimeout(3000));
                    return true;
                } catch (Exception ignored) {
                    // 尝试下一个候选按钮
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /**
     * 判断定位器对应元素是否被禁用
     */
    private boolean isLocatorDisabled(Locator locator) {
        try {
            Object disabled = locator.evaluate(
                    "el => el.hasAttribute('disabled') || el.getAttribute('aria-disabled') === 'true' || /disabled/i.test((el.className && el.className.toString()) || '')");
            return Boolean.TRUE.equals(disabled);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 处理投递成功弹窗
     *
     * @return 解析到的成功投递数量；未找到或未解析到成功弹窗时返回 -1
     */
    private int handleDeliverySuccessDialog() {
        int parsedSuccessNum = -1;
        try {
            // 弹窗处理前检查停止指令
            if (shouldStop()) {
                return parsedSuccessNum;
            }
            sleepInterruptibleMillis(2000L);
            if (shouldStop()) {
                return parsedSuccessNum;
            }

            Locator successContent = page.locator("//div[@class='successContent']");
            if (successContent.count() > 0) {
                String text = successContent.textContent();
                if (text != null && text.contains("快来扫码下载")) {
                    log.info("检测到下载App弹窗，关闭中...");
                    // 关闭弹窗
                    Locator closeButton = page.locator("[class*='van-icon van-icon-cross van-popup__close-icon van-popup__close-icon--top-right']");
                    if (closeButton.count() > 0) {
                        closeButton.click();
                        log.info("成功关闭下载App弹窗");
                    }
                }
            }

            // 兼容提示弹框：投递成功N个，未投递M个（更稳健选择器）
            Locator elDialogBody = page.locator(".el-dialog__body");
            if (elDialogBody.count() > 0) {
                String dialogText = elDialogBody.first().innerText();
                if (dialogText != null && dialogText.contains("投递成功")) {
                    DeliveryResult result = parseDeliveryResult(dialogText);
                    Integer successNum = result == null ? null : result.successNum;
                    Integer failNum = result == null ? null : result.failNum;
                    log.info("[51job] 投递结果：成功 {} 个，未投递 {} 个", successNum, failNum);
                    sendProgress(String.format("投递结果：成功 %s 个，未投递 %s 个",
                            successNum == null ? "?" : successNum,
                            failNum == null ? "?" : failNum), null, null);

                    if (successNum != null) {
                        parsedSuccessNum = successNum;
                    }

                    // 优先点击“确定/关闭”按钮，其次点右上角关闭，再次退格键
                    try {
                        Locator okBtn = page.locator(".el-dialog__footer button:has-text('确定'), .el-message-box__btns button:has-text('确定')");
                        if (okBtn.count() > 0) {
                            okBtn.first().click();
                        } else {
                            // 1) 点击关闭图标的父按钮
                            Locator iconClose = page.locator("i.el-dialog__close.el-icon.el-icon-close");
                            boolean closed = false;
                            if (iconClose.count() > 0 && iconClose.first().isVisible()) {
                                try {
                                    // 有些站点图标本身不接收点击，点击其父按钮更稳定
                                    iconClose.first().evaluate("el => el.parentElement && el.parentElement.click()");
                                    closed = true;
                                } catch (Exception ignored) {}
                            }
                            // 2) 直接点击 header 关闭按钮（带 aria-label="Close"）
                            if (!closed) {
                                Locator headerBtn = page.locator("button.el-dialog__headerbtn, .el-dialog__header button.el-dialog__headerbtn, button[aria-label='Close']");
                                if (headerBtn.count() > 0 && headerBtn.first().isVisible()) {
                                    try {
                                        headerBtn.first().click(new Locator.ClickOptions().setForce(true).setTimeout(2000));
                                        closed = true;
                                    } catch (Exception ignored) {}
                                }
                            }
                            // 3) JS 兜底点击
                            if (!closed) {
                                try {
                                    page.evaluate("document.querySelector('button.el-dialog__headerbtn')?.click() || document.querySelector('button[aria-label=\\'Close\\']')?.click() ");
                                    closed = true;
                                } catch (Exception ignored) {}
                            }
                            // 4) 最终兜底：按 ESC
                            if (!closed) {
                                page.keyboard().press("Escape");
                            }
                        }
                        sleepInterruptibleMillis(1000L);
                    } catch (Exception ignored) {}
                }
            }

            // 统一尝试关闭任何残留的弹框覆盖层
            closeAnyModalOverlays();
            // 弹窗处理后再次检测是否出现“日投递上限”提示
            try {
                if (detectDailyLimitToast51job()) {
                    reachedDailyLimit = true;
                    log.warn("处理成功弹窗后，检测到 51job 日投递上限提示，停止当前页");
                }
            } catch (Exception ignored) {}
        } catch (Exception e) {
            log.debug("未找到投递成功弹窗或处理失败: {}", e.getMessage());
        }
        return parsedSuccessNum;
    }

    /**
     * 处理单独投递申请弹窗
     * <p>
     * 使用通用选择器关闭弹窗，避免依赖脆弱的绝对路径。
     */
    private void handleSeparateDeliveryDialog() {
        try {
            // 弹窗处理前检查停止指令
            if (shouldStop()) {
                return;
            }
            Locator dialogBody = page.locator(".el-dialog__body");
            if (dialogBody.count() == 0) {
                return;
            }
            String text = null;
            try {
                text = dialogBody.first().innerText();
            } catch (Exception ignored) {}
            if (text != null && text.contains("需要到企业招聘平台单独申请")) {
                log.info("检测到单独投递申请弹窗，关闭中...");
                boolean closed = false;
                // 1) 通用头部关闭按钮
                Locator headerClose = page.locator(".el-dialog__headerbtn, button[aria-label='Close']");
                if (headerClose.count() > 0) {
                    try {
                        headerClose.first().click(new Locator.ClickOptions().setForce(true).setTimeout(2000));
                        closed = true;
                    } catch (Exception ignored) {}
                }
                // 2) 通用“确定/关闭”按钮
                if (!closed) {
                    Locator okBtn = page.locator("button:has-text('确定'), button:has-text('关闭')");
                    if (okBtn.count() > 0) {
                        try {
                            okBtn.first().click(new Locator.ClickOptions().setForce(true).setTimeout(2000));
                            closed = true;
                        } catch (Exception ignored) {}
                    }
                }
                // 3) 兜底统一关闭所有弹框覆盖层
                if (!closed) {
                    closeAnyModalOverlays();
                } else {
                    sleepInterruptibleMillis(1000L);
                }
                log.info("成功关闭单独投递申请弹窗");
            }
        } catch (Exception e) {
            log.debug("未找到单独投递申请弹窗或处理失败: {}", e.getMessage());
        }
    }

    /**
     * 尝试在弹窗或快捷沟通入口中填入招呼语/求职附言，并提交发送。
     * <p>
     * 该方法是“尽力而为”的增强逻辑：未检测到输入框或任何步骤失败时只记录 debug 日志，
     * 绝不抛出异常，也不影响正常投递流程与成功数量统计。
     * </p>
     *
     * @param greeting 已解析出的招呼语，空白时直接跳过
     * @return true 表示已成功填入并触发提交/发送
     */
    boolean tryFillGreetingOrCoverLetter(String greeting) {
        if (page == null || shouldStop()) {
            return false;
        }
        String message = sanitizeGreeting(greeting);
        if (message == null) {
            log.debug("[51job] 招呼语为空，跳过求职附言/快捷沟通填写");
            return false;
        }

        // 1) 优先处理批量投递后出现的“求职附言/给HR留言/打招呼/自我介绍”弹窗输入框
        try {
            Locator input = findFirstVisibleEditable(GREETING_INPUT_SELECTORS);
            if (input != null) {
                if (!fillGreetingInput(input, message)) {
                    log.debug("[51job] 检测到求职附言输入框，但写入招呼语失败，继续正常投递流程");
                    return false;
                }
                boolean submitted = clickGreetingSubmitButton();
                if (!submitted) {
                    // 找不到明确的提交按钮时，尝试在输入框中回车提交
                    try {
                        input.press("Enter");
                        submitted = true;
                    } catch (Exception e) {
                        log.debug("[51job] 附言输入框回车提交失败: {}", e.getMessage());
                    }
                }
                log.info("[51job] 已自动填入求职附言/招呼语{}", submitted ? "并提交" : "（未找到提交按钮）");
                sleepInterruptibleMillis(1000L);
                return submitted;
            }
        } catch (Exception e) {
            log.debug("[51job] 处理求职附言弹窗失败（忽略并继续投递）: {}", e.getMessage());
        }

        // 2) 没有附言弹窗时，检查是否为快捷沟通/聊一聊入口，存在可见聊天输入框则自动填入并发送
        try {
            Locator chatInput = findFirstVisibleEditable(CHAT_INPUT_SELECTORS);
            if (chatInput != null) {
                if (!fillGreetingInput(chatInput, message)) {
                    log.debug("[51job] 检测到快捷沟通输入框，但写入招呼语失败，继续正常投递流程");
                    return false;
                }
                boolean sent = clickChatSendButton(chatInput);
                log.info("[51job] 已自动填入快捷沟通招呼语{}", sent ? "并发送" : "（发送未确认）");
                sleepInterruptibleMillis(1000L);
                return sent;
            }
        } catch (Exception e) {
            log.debug("[51job] 处理快捷沟通入口失败（忽略并继续投递）: {}", e.getMessage());
        }

        // 页面没有附言/聊天输入框属于正常情况：只记录 debug 日志，不阻塞、不误判失败
        log.debug("[51job] 当前页面未出现求职附言或快捷沟通输入框，跳过招呼语填写，继续正常投递流程");
        return false;
    }

    /**
     * 在给定选择器中查找第一个可见且可编辑的输入框
     */
    private Locator findFirstVisibleEditable(String... selectors) {
        if (selectors == null) {
            return null;
        }
        for (String selector : selectors) {
            try {
                Locator candidates = page.locator(selector);
                int count = candidates.count();
                for (int i = 0; i < count; i++) {
                    Locator item = candidates.nth(i);
                    try {
                        if (!item.isVisible()) continue;
                        if (isLocatorDisabled(item)) continue;
                        return item;
                    } catch (Exception ignored) {
                        // 尝试下一个候选输入框
                    }
                }
            } catch (Exception ignored) {
                // 尝试下一个选择器
            }
        }
        return null;
    }

    /**
     * 向输入框写入招呼语，兼容 textarea/input 与 contenteditable 富文本输入框
     */
    private boolean fillGreetingInput(Locator input, String message) {
        try {
            input.click(new Locator.ClickOptions().setTimeout(2000));
        } catch (Exception ignored) {
        }
        try {
            Object tagObj = input.evaluate("el => (el.tagName || '').toLowerCase()");
            String tag = tagObj instanceof String ? (String) tagObj : "";
            if ("textarea".equals(tag) || "input".equals(tag)) {
                // fill 会正确触发前端框架的 input/change 事件
                input.fill(message);
            } else {
                // contenteditable 富文本输入框：写入文本并派发 input 事件
                input.evaluate("(el, msg) => { el.innerText = msg; el.dispatchEvent(new Event('input', { bubbles: true })); }", message);
            }
            return true;
        } catch (Exception e) {
            log.debug("[51job] 写入招呼语失败，尝试 JS 兜底: {}", e.getMessage());
            try {
                input.evaluate("(el, msg) => { el.value = msg; el.dispatchEvent(new Event('input', { bubbles: true })); el.dispatchEvent(new Event('change', { bubbles: true })); }", message);
                return true;
            } catch (Exception ex) {
                log.debug("[51job] JS 兜底写入招呼语失败: {}", ex.getMessage());
                return false;
            }
        }
    }

    /**
     * 点击求职附言弹窗中的提交/确定按钮
     */
    private boolean clickGreetingSubmitButton() {
        for (String selector : GREETING_SUBMIT_SELECTORS) {
            try {
                if (clickFirstVisibleEnabled(page.locator(selector))) {
                    return true;
                }
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    /**
     * 点击快捷沟通/聊一聊入口的发送按钮，找不到按钮时回退为回车发送
     */
    private boolean clickChatSendButton(Locator chatInput) {
        String[] sendSelectors = new String[]{
                ".chat-input button:has-text('发送')",
                ".chat-window button:has-text('发送')",
                ".el-dialog button:has-text('发送')",
                "button:has-text('发送')"
        };
        for (String selector : sendSelectors) {
            try {
                if (clickFirstVisibleEnabled(page.locator(selector))) {
                    return true;
                }
            } catch (Exception ignored) {
            }
        }
        try {
            chatInput.press("Enter");
            return true;
        } catch (Exception e) {
            log.debug("[51job] 快捷沟通回车发送失败: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 跳转到指定页码
     * <p>
     * 优先点击分页器下一页按钮，找不到时再回退到 #jump_page 输入框 + 通用跳转按钮。
     * 翻页前清空 currentPageJobIds，翻页后等待列表刷新。
     */
    private boolean jumpToPage(int pageNum) {
        for (int retry = 0; retry < 3; retry++) {
            try {
                // 翻页前检查停止指令
                if (shouldStop()) {
                    return false;
                }

                // 跳页前先尝试关闭可能遮挡操作的弹框
                closeAnyModalOverlays();

                // 翻页前清空上一页 jobId 缓存，避免串页
                clearCurrentPageJobIds();

                // 1) 优先点击分页器下一页/目标页码按钮
                boolean navigated = clickNextPageButton(pageNum);

                // 2) 兜底：输入页码并点击通用跳转按钮
                if (!navigated) {
                    navigated = jumpByPageInput(pageNum);
                }

                if (!navigated) {
                    log.warn("[51job] 未找到可用的翻页控件，无法跳转到第{}页", pageNum);
                    return false;
                }

                // 滚动到页面顶部
                page.evaluate("window.scrollTo(0, 0)");

                // 等待列表/接口响应刷新
                try {
                    page.waitForLoadState(com.microsoft.playwright.options.LoadState.NETWORKIDLE,
                            new Page.WaitForLoadStateOptions().setTimeout(5000));
                } catch (Exception ignored) {}
                if (shouldStop()) {
                    return false;
                }
                try {
                    page.waitForSelector("div.ick, span.ick, .joblist-item",
                            new Page.WaitForSelectorOptions()
                                    .setState(WaitForSelectorState.VISIBLE)
                                    .setTimeout(10000));
                } catch (Exception ignored) {}
                sleepInterruptibleMillis(2000L);
                // 翻页等待后检查停止指令
                if (shouldStop()) {
                    return false;
                }

                log.info("成功跳转到第{}页", pageNum);
                return true;
            } catch (Exception e) {
                log.warn("跳转到第{}页失败，重试第{}次: {}", pageNum, retry + 1, e.getMessage());
                sleepInterruptibleMillis(1000L);
                if (shouldStop()) {
                    return false;
                }

                // 检查是否出现异常，如果出现则刷新页面
                if (checkAccessVerification()) {
                    return false;
                }
                page.reload();
                sleepInterruptibleMillis(2000L);
                if (shouldStop()) {
                    return false;
                }
            }
        }
        return false;
    }

    /**
     * 点击分页器下一页按钮或目标页码按钮
     */
    private boolean clickNextPageButton(int pageNum) {
        String[] selectors = new String[]{
                "button.btn-next:not([disabled])",
                ".el-pagination .btn-next:not([disabled])",
                ".el-pagination .btn-next"
        };
        for (String selector : selectors) {
            try {
                Locator candidates = page.locator(selector);
                int count = candidates.count();
                for (int i = 0; i < count; i++) {
                    Locator btn = candidates.nth(i);
                    if (!btn.isVisible()) continue;
                    if (isLocatorDisabled(btn)) continue;
                    btn.click(new Locator.ClickOptions().setTimeout(3000));
                    return true;
                }
            } catch (Exception ignored) {
            }
        }
        // 尝试直接点击目标页码按钮（li.number 的文本精确匹配页码）
        try {
            Locator pageNumbers = page.locator("li.number");
            int count = pageNumbers.count();
            for (int i = 0; i < count; i++) {
                Locator item = pageNumbers.nth(i);
                try {
                    if (!item.isVisible()) continue;
                    String text = item.innerText();
                    if (text != null && text.trim().equals(String.valueOf(pageNum))) {
                        item.click(new Locator.ClickOptions().setTimeout(3000));
                        return true;
                    }
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
        return false;
    }

    /**
     * 通过 #jump_page 输入页码并点击通用跳转按钮
     */
    private boolean jumpByPageInput(int pageNum) {
        try {
            Locator pageInput = page.locator("#jump_page");
            if (pageInput.count() == 0) {
                return false;
            }
            sleepInterruptibleMillis(1000L);
            pageInput.first().click();
            pageInput.first().fill("");
            pageInput.first().fill(String.valueOf(pageNum));

            // 点击通用跳转按钮
            Locator jumpButton = page.locator("span.jumpPage, button.jumpPage, .bottom-page button:has-text('确定')");
            if (jumpButton.count() > 0) {
                jumpButton.first().click();
                return true;
            }
            // 没有跳转按钮时尝试回车提交
            pageInput.first().press("Enter");
            return true;
        } catch (Exception e) {
            log.debug("[51job] 输入页码跳转失败: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 统一关闭可能出现的弹框覆盖层（ElementUI/VanPopup 等）。
     */
    private void closeAnyModalOverlays() {
        try {
            boolean closedOnce = false;
            for (int t = 0; t < 3; t++) {
                boolean closedThisRound = false;
                Locator headerClose = page.locator("button.el-dialog__headerbtn, button[aria-label='Close']");
                if (headerClose.count() > 0 && headerClose.first().isVisible()) {
                    try {
                        headerClose.first().click(new Locator.ClickOptions().setForce(true).setTimeout(2000));
                        closedThisRound = true;
                    } catch (Exception ignored) {}
                }
                // 直接点击关闭图标或其父按钮
                Locator iconClose = page.locator("i.el-dialog__close.el-icon.el-icon-close");
                if (iconClose.count() > 0 && iconClose.first().isVisible()) {
                    try {
                        iconClose.first().evaluate("el => el.parentElement && el.parentElement.click()");
                        closedThisRound = true;
                    } catch (Exception ignored) {}
                }
                Locator okBtn = page.locator(".el-dialog__footer button:has-text('确定'), .el-message-box__btns button:has-text('确定')");
                if (okBtn.count() > 0 && okBtn.first().isVisible()) {
                    okBtn.first().click();
                    closedThisRound = true;
                }
                // JS 一次性点击所有可能的关闭按钮，作为强兜底
                if (!closedThisRound) {
                    try {
                        page.evaluate("document.querySelectorAll('button.el-dialog__headerbtn, button[aria-label=\\'Close\\']').forEach(b=>b.click())");
                    } catch (Exception ignored) {}
                }
                Locator popupClose = page.locator(".van-popup__close-icon, .van-icon-cross");
                if (popupClose.count() > 0 && popupClose.first().isVisible()) {
                    popupClose.first().click();
                    closedThisRound = true;
                }
                if (!closedThisRound) break;
                closedOnce = true;
                sleepInterruptibleMillis(1000L);
            }
            if (closedOnce) {
                // 等待弹层移除
                try { page.waitForSelector(".el-dialog__wrapper, .van-popup", new Page.WaitForSelectorOptions().setState(WaitForSelectorState.DETACHED).setTimeout(2000)); } catch (Exception ignored) {}
            }
        } catch (Exception e) {
            log.debug("关闭弹框覆盖层失败: {}", e.getMessage());
        }
    }

    /**
     * 检查是否需要登录
     */
    private boolean checkNeedLogin() {
        try {
            Locator loginElement = page.locator("//a[contains(@class, 'uname')]");
            if (loginElement.count() > 0) {
                String text = loginElement.textContent();
                return text != null && text.contains("登录");
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 检测 51job 页面是否出现“日投递上限”提示的浮框（短暂存在，需及时检查）。
     */
    private boolean detectDailyLimitToast51job() {
        try {
            for (String kw : DAILY_LIMIT_KEYWORDS) {
                Locator textToast = page.locator("text=" + kw);
                if (textToast.count() > 0 && textToast.first().isVisible()) {
                    return true;
                }
            }
            Locator msg = page.locator(".el-message, .el-message--info, .toast, .message, div[role='alert'], .el-notification__content");
            if (msg.count() > 0) {
                java.util.List<String> texts = new java.util.ArrayList<>();
                try { texts = msg.allInnerTexts(); } catch (Exception ignored) {}
                for (String t : texts) {
                    if (isDailyLimitMessage(t)) return true;
                }
            }
            Object foundObj = page.evaluate("() => { const kws = ['今日投递太多','您今日投递太多','休息一下明天再来','达到上限','次数过多','投递已达上限','今日投递上限']; const bodyText = document.body ? (document.body.innerText || '') : ''; return kws.some(k=>bodyText.includes(k)); }");
            if (foundObj instanceof Boolean) {
                return (Boolean) foundObj;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 检查是否出现访问验证
     */
    private boolean checkAccessVerification() {
        try {
            Locator wafTitle = page.locator("//p[@class='waf-nc-title']");
            Locator wafScript = page.locator("script[name^='aliyunwaf_']");
            Locator verifyText = page.locator("text=访问验证, text=请按住滑块");
            if ((wafTitle.count() > 0 && wafTitle.first().isVisible()) || wafScript.count() > 0 || verifyText.count() > 0) {
                log.error("出现访问验证，需要手动处理");
                return true;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 检测 51job 页面是否显示“无职位/没有符合条件的职位”等提示。
     */
    private boolean detectNoJobs51job() {
        try {
            String[] kws = new String[]{
                    "暂无职位", "没有符合条件的职位", "暂无符合条件职位", "暂无符合职位", "暂无相关职位"
            };
            for (String kw : kws) {
                Locator t = page.locator("text=" + kw);
                if (t.count() > 0 && t.first().isVisible()) {
                    return true;
                }
            }
            // 常见空态容器（若存在则进一步通过文本确认）
            Locator empty = page.locator(".el-empty, .empty, .no-result, .no_res");
            if (empty.count() > 0) {
                java.util.List<String> texts = new java.util.ArrayList<>();
                try { texts = empty.allInnerTexts(); } catch (Exception ignored) {}
                for (String t : texts) {
                    if (t == null) continue;
                    String tt = t.replace('\n', ' ').trim();
                    for (String kw : kws) {
                        if (tt.contains(kw)) return true;
                    }
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 构建搜索URL（包级可见，便于单元测试）
     * <p>
     * 规则：
     * 1) 关键词做 trim 与 UTF-8 URL 编码；空白关键词返回空串；
     * 2) 去掉 search?& 开头多余的 &，首个参数紧跟 ? 之后；
     * 3) 正确拼接 jobArea 与 salary 列表参数。
     */
    String buildSearchUrl(String keyword) {
        if (keyword == null || keyword.trim().isEmpty()) {
            return "";
        }
        String encodedKeyword = URLEncoder.encode(keyword.trim(), StandardCharsets.UTF_8);

        StringBuilder params = new StringBuilder();
        if (config != null) {
            params.append(JobUtils.appendListParam("jobArea", config.getJobArea()));
            params.append(JobUtils.appendListParam("salary", config.getSalary()));
        }
        params.append("&keyword=").append(encodedKeyword);

        // 去掉首个参数前多余的 &
        String paramStr = params.toString();
        if (paramStr.startsWith("&")) {
            paramStr = paramStr.substring(1);
        }
        return BASE_URL + paramStr;
    }

    // ========== 招呼语解析（包级可见，便于单元测试） ==========

    /**
     * 解析本次投递应发送的招呼语/求职附言（包级可见，便于单元测试）。
     * <ul>
     *     <li>开启 AI 且 AiService 可用、存在技能介绍时，调用 AI 生成简洁求职附言/招呼语；</li>
     *     <li>AI 调用失败或返回空白时，优雅降级为配置的自定义招呼语；</li>
     *     <li>未开启 AI 时直接返回清洗后的自定义招呼语；</li>
     *     <li>最终为空则返回 null，沿用 51job 默认投递行为。</li>
     * </ul>
     *
     * @param jobContext 当前投递岗位上下文（公司/职位信息等，可为空）
     * @return 清洗后的招呼语，空白时返回 null
     */
    String resolveGreetingMessage(String jobContext) {
        Job51Config effectiveConfig = resolveEffectiveConfig();
        // 清洗自定义招呼语（去首尾空白、多余换行与包裹引号）
        String baseSayHi = effectiveConfig == null ? null : sanitizeGreeting(effectiveConfig.getSayHi());
        boolean enableAI = effectiveConfig != null && Boolean.TRUE.equals(effectiveConfig.getEnableAI());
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
            String prompt = buildGreetingPrompt(introduce.trim(), jobContext, baseSayHi);
            String generated = sanitizeGreeting(aiService.sendRequest(prompt));
            if (generated != null) {
                return generated;
            }
            log.warn("[51job] AI生成的招呼语为空，降级使用自定义招呼语");
            return baseSayHi;
        } catch (Exception e) {
            log.warn("[51job] AI生成招呼语失败，降级使用自定义招呼语: {}", e.getMessage());
            return baseSayHi;
        }
    }

    /**
     * 获取当前生效配置：优先使用显式设置的 config，缺失时尝试从 ConfigService 兜底读取
     */
    private Job51Config resolveEffectiveConfig() {
        // 每次页面过滤前优先从数据库刷新配置，保证任务运行期间新增的黑名单/城市筛选立即生效
        if (configService != null) {
            try {
                Job51Config latest = configService.getJob51Config();
                if (latest != null) {
                    this.config = latest;
                    return latest;
                }
            } catch (Exception e) {
                log.debug("[51job] 从 ConfigService 读取最新配置失败，回退当前配置: {}", e.getMessage());
            }
        }
        return config;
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
     * 构造简洁的 AI 求职附言/招呼语提示词
     */
    private String buildGreetingPrompt(String introduce, String jobContext, String reference) {
        StringBuilder sb = new StringBuilder();
        sb.append("请根据以下信息生成一段简洁友好的中文求职附言/打招呼语，不超过80字，只输出招呼语正文，不要添加解释或引号。\n");
        sb.append("个人技能介绍：").append(introduce).append("\n");
        if (jobContext != null && !jobContext.isBlank()) {
            sb.append("目标岗位信息：").append(jobContext.trim()).append("\n");
        }
        if (reference != null && !reference.isBlank()) {
            sb.append("参考招呼语：").append(reference).append("\n");
        }
        return sb.toString();
    }

    /**
     * 清空当前页 jobId 与岗位元数据缓存（线程安全）。
     * 切换关键词与翻页前都会调用，避免上一页/上一关键词的数据串入。
     */
    private void clearCurrentPageJobIds() {
        synchronized (currentPageJobIds) {
            currentPageJobIds.clear();
        }
        synchronized (currentPageJobs) {
            currentPageJobs.clear();
        }
    }

    /**
     * 采集当前页所有岗位的 jobId（解析 jobdetail 链接/数据属性）
     */
    private List<Long> collectJobIdsOnPage() {
        List<Long> ids = new ArrayList<>();
        try {
            // 1) 解析常见 jobdetail 链接形态
            Locator anchors = page.locator(
                    "a[href*='/pc/jobdetail?jobId='], " +
                    "a[href*='/pc/jobdetail'], " +
                    "a[href*='jobs.51job.com/'], " +
                    "a.jname[href]"
            );
            int count = anchors.count();
            for (int i = 0; i < count; i++) {
                try {
                    String href = anchors.nth(i).getAttribute("href");
                    Long id = parseJobIdFromHref(href);
                    if (id != null) ids.add(id);
                } catch (Exception ignored) {}
            }

            // 2) 解析卡片上的数据属性（部分页面存在）
            try {
                Locator cards = page.locator("[data-jobid], [data-analysis-jobid], [data-job-id]");
                int c = cards.count();
                for (int i = 0; i < c; i++) {
                    try {
                        String v = null;
                        Locator card = cards.nth(i);
                        v = v == null ? card.getAttribute("data-jobid") : v;
                        v = v == null ? card.getAttribute("data-analysis-jobid") : v;
                        v = v == null ? card.getAttribute("data-job-id") : v;
                        if (v != null) {
                            try {
                                Long id = Long.parseLong(v.replaceAll("[^0-9]", ""));
                                if (id != null) ids.add(id);
                            } catch (Exception ignored) {}
                        }
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}

            // 去重
            java.util.Set<Long> uniq = new java.util.LinkedHashSet<>(ids);
            ids = new java.util.ArrayList<>(uniq);

            // 记录采集到的数量与部分样例，便于诊断
            try {
                if (!ids.isEmpty()) {
                    String sample = ids.stream().limit(5).map(String::valueOf).collect(java.util.stream.Collectors.joining(", "));
                    log.info("[51job] 当前页采集到 {} 个 jobId, 示例: {}", ids.size(), sample);
                } else {
                    // 采集为空：按用户约定视为达到投递上限/页面结构变化，立即通知并停止
                    log.warn("[51job] 当前页未采集到任何 jobId，可能页面结构变化或选择器不匹配");
                    // 向前端推送警告，便于按钮重置
                    sendProgress("[51job] 当前页未采集到任何 jobId，可能页面结构变化或选择器不匹配", null, null);
                    // 设置达上限标记，外层循环将终止
                    reachedDailyLimit = true;
                }
            } catch (Exception ignored) {}
        } catch (Exception e) {
            log.debug("采集当前页 jobId 失败: {}", e.getMessage());
        }
        return ids;
    }

    /**
     * 从 job 详情链接中解析 jobId（包级可见，便于单元测试）
     */
    Long parseJobIdFromHref(String href) {
        if (href == null || href.trim().isEmpty()) return null;
        String h = href.trim();
        try {
            Matcher m = Pattern.compile("[?&]jobId=(\\d+)").matcher(h);
            if (m.find()) {
                return Long.parseLong(m.group(1));
            }
            Matcher m2 = Pattern.compile("/(\\d+)\\.html").matcher(h);
            if (m2.find()) {
                return Long.parseLong(m2.group(1));
            }
            // 兜底：从路径段中找较长数字片段
            Matcher m3 = Pattern.compile("(\\d{5,})").matcher(h);
            if (m3.find()) {
                return Long.parseLong(m3.group(1));
            }
        } catch (Exception ignored) {}
        return null;
    }

    /**
     * 解析投递结果弹窗文案，返回成功数与未投递数（包级可见，便于单元测试）
     * 例如："投递成功12个，未投递3个" -> successNum=12, failNum=3
     */
    DeliveryResult parseDeliveryResult(String dialogText) {
        DeliveryResult result = new DeliveryResult();
        if (dialogText == null || dialogText.trim().isEmpty()) {
            return result;
        }
        try {
            Matcher m1 = Pattern.compile("(?:投递成功|成功投递)\\D*(\\d+)").matcher(dialogText);
            if (m1.find()) {
                result.successNum = Integer.parseInt(m1.group(1));
            }
            Matcher m2 = Pattern.compile("(?:未投递|投递失败)\\D*(\\d+)").matcher(dialogText);
            if (m2.find()) {
                result.failNum = Integer.parseInt(m2.group(1));
            }
        } catch (Exception ignored) {}
        return result;
    }

    /**
     * 判断文案是否属于日投递上限提示（包级可见，便于单元测试）
     */
    boolean isDailyLimitMessage(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (String kw : DAILY_LIMIT_KEYWORDS) {
            if (text.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 投递结果解析对象：成功数与未投递数
     */
    public static class DeliveryResult {
        /** 成功投递数量，未解析到时为 null */
        public Integer successNum;
        /** 未投递数量，未解析到时为 null */
        public Integer failNum;

        public Integer getSuccessNum() {
            return successNum;
        }

        public Integer getFailNum() {
            return failNum;
        }

        @Override
        public String toString() {
            return "DeliveryResult{successNum=" + successNum + ", failNum=" + failNum + "}";
        }
    }

    /**
     * 格式化时长
     */
    private String formatDuration(long millis) {
        long seconds = millis / 1000;
        long minutes = seconds / 60;
        long hours = minutes / 60;

        if (hours > 0) {
            return String.format("%d小时%d分钟", hours, minutes % 60);
        } else if (minutes > 0) {
            return String.format("%d分钟%d秒", minutes, seconds % 60);
        } else {
            return String.format("%d秒", seconds);
        }
    }

    /**
     * 发送进度消息
     */
    private void sendProgress(String message, Integer current, Integer total) {
        if (progressCallback != null) {
            progressCallback.accept(message, current, total);
        }
    }

    /**
     * 检查是否应该停止
     */
    private boolean shouldStop() {
        return shouldStopCallback != null && shouldStopCallback.get();
    }

    /**
     * 可中断休眠辅助方法：将休眠拆分为每 200ms 一小段，每段前检查 shouldStop()，
     * 一旦收到停止指令立即返回，确保点击暂停/停止后 1 秒内退出。
     *
     * @param millis 计划休眠的毫秒数
     * @return true 表示完整休眠结束；false 表示休眠期间收到停止指令并提前返回
     */
    private boolean sleepInterruptibleMillis(long millis) {
        if (millis <= 0) {
            return !shouldStop();
        }
        long deadline = System.currentTimeMillis() + millis;
        while (true) {
            if (shouldStop()) {
                return false;
            }
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) {
                return true;
            }
            long slice = Math.min(200L, remaining);
            try {
                Thread.sleep(slice);
            } catch (InterruptedException e) {
                // 被中断时恢复中断标记并立即返回，交由上层判断停止
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /**
     * 从JSON文本中提取jobId列表（包级可见，便于单元测试）
     * 兼容 data.items / data.jobList / data.list / data.jobs / resultbody.job.items / job.items / resultbody.items
     */
    List<Long> extractJobIdsFromJson(String json) {
        List<Long> jobIds = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) {
            return jobIds;
        }

        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            com.fasterxml.jackson.databind.JsonNode root = mapper.readTree(json);

            // 兼容多种列表命名
            com.fasterxml.jackson.databind.JsonNode list = root.path("data").path("items");
            if (!list.isArray()) list = root.path("data").path("jobList");
            if (!list.isArray()) list = root.path("data").path("list");
            if (!list.isArray()) list = root.path("data").path("jobs");
            if (!list.isArray()) list = root.path("resultbody").path("job").path("items");
            if (!list.isArray()) list = root.path("job").path("items");
            if (!list.isArray()) list = root.path("resultbody").path("items");

            if (!list.isArray()) {
                return jobIds;
            }

            // 提取每个jobId
            for (com.fasterxml.jackson.databind.JsonNode item : list) {
                com.fasterxml.jackson.databind.JsonNode jobIdNode = item.path("jobId");
                if (!jobIdNode.isMissingNode() && !jobIdNode.isNull()) {
                    try {
                        Long jobId = jobIdNode.isTextual()
                                ? Long.parseLong(jobIdNode.asText().trim())
                                : jobIdNode.asLong();
                        if (jobId != null && jobId > 0) {
                            jobIds.add(jobId);
                        }
                    } catch (Exception e) {
                        // 忽略单个解析失败
                    }
                }
            }

        } catch (Exception e) {
            log.warn("[51job] 解析JSON提取jobId失败: {}", e.getMessage());
        }

        return jobIds;
    }

    /**
     * 从搜索接口 JSON 中解析当前页岗位元数据列表（包级可见，便于单元测试）。
     * 字段映射与入库逻辑保持一致，用于投递前本地强过滤。
     */
    List<Job51JobFilter.Job51JobSnapshot> extractJobSnapshotsFromJson(String json) {
        List<Job51JobFilter.Job51JobSnapshot> snapshots = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) {
            return snapshots;
        }
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            com.fasterxml.jackson.databind.JsonNode root = mapper.readTree(json);

            // 兼容多种列表命名（与 extractJobIdsFromJson 保持一致）
            com.fasterxml.jackson.databind.JsonNode list = root.path("data").path("items");
            if (!list.isArray()) list = root.path("data").path("jobList");
            if (!list.isArray()) list = root.path("data").path("list");
            if (!list.isArray()) list = root.path("data").path("jobs");
            if (!list.isArray()) list = root.path("resultbody").path("job").path("items");
            if (!list.isArray()) list = root.path("job").path("items");
            if (!list.isArray()) list = root.path("resultbody").path("items");
            if (!list.isArray()) {
                return snapshots;
            }

            for (com.fasterxml.jackson.databind.JsonNode item : list) {
                Long jobId = readJobId(item.path("jobId"));
                if (jobId == null) {
                    continue;
                }
                Job51JobFilter.Job51JobSnapshot snapshot = new Job51JobFilter.Job51JobSnapshot();
                snapshot.setJobId(jobId);
                snapshot.setJobTitle(readText(item, "jobName", "jobTitle", "title"));
                snapshot.setSalaryText(readText(item, "provideSalaryString", "salaryDesc", "salary", "salaryText"));
                snapshot.setExperience(readText(item, "workYearString", "workYear", "requireWorkYears"));
                snapshot.setDegree(readText(item, "degreeString", "degree", "requireEduLevel"));
                snapshot.setCompanyName(readText(item, "fullCompanyName", "companyName", "ctmName"));
                snapshot.setIndustry(readText(item, "industryType1Str", "industry", "compIndustry"));
                snapshot.setCompanySize(readText(item, "companySizeString", "companySize", "compScale"));
                snapshot.setHrName(readText(item, "hrName", "recruiterName"));
                snapshot.setHrTitle(readText(item, "hrPosition", "recruiterTitle"));
                snapshot.setJobArea(readText(item, "jobAreaString", "jobArea", "cityName"));
                snapshots.add(snapshot);
            }
        } catch (Exception e) {
            log.warn("[51job] 解析JSON提取岗位元数据失败: {}", e.getMessage());
        }
        return snapshots;
    }

    /** 从 JSON 节点按候选字段名依次读取文本，返回首个非空值 */
    private static String readText(com.fasterxml.jackson.databind.JsonNode item, String... keys) {
        for (String key : keys) {
            String value = safeText(item.path(key));
            if (value != null && !value.isEmpty()) {
                return value;
            }
        }
        return null;
    }

    /** 安全读取 JSON 节点文本，忽略 null/"null" */
    private static String safeText(com.fasterxml.jackson.databind.JsonNode node) {
        try {
            String value = node.asText(null);
            return (value == null || "null".equals(value)) ? null : value;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 解析 jobId 节点为 Long，失败返回 null */
    private static Long readJobId(com.fasterxml.jackson.databind.JsonNode node) {
        try {
            if (node == null || node.isMissingNode() || node.isNull()) {
                return null;
            }
            String value = node.asText(null);
            if (value == null || value.trim().isEmpty() || "null".equalsIgnoreCase(value)) {
                return null;
            }
            long id = Long.parseLong(value.trim());
            return id > 0 ? id : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 返回第一个非空白字符串 */
    private static String firstNonBlank(String first, String second) {
        if (!isBlank(first)) {
            return first;
        }
        if (!isBlank(second)) {
            return second;
        }
        return first;
    }

    /** 判断字符串是否为空白 */
    private static boolean isBlank(String text) {
        return text == null || text.trim().isEmpty();
    }

    /** null 转空串，便于日志输出 */
    private static String nullToEmpty(String text) {
        return text == null ? "" : text;
    }
}
