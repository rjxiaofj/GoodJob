// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.service;

import com.goodjob.application.service.ConfigService;
import com.goodjob.worker.dto.JobProgressMessage;
import com.goodjob.worker.manager.PlaywrightManager;
import com.goodjob.worker.zhilian.ZhiLian;
import com.goodjob.worker.zhilian.ZhilianConfig;
import com.microsoft.playwright.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 智联招聘任务服务
 * 管理智联招聘平台的投递任务执行和状态
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ZhilianJobService implements JobPlatformService {
    private static final String PLATFORM = "zhilian";

    private final PlaywrightManager playwrightManager;
    private final ObjectProvider<ZhiLian> zhilianProvider;
    private final ConfigService configService;

    private volatile boolean isRunning = false;
    private volatile boolean shouldStop = false;

    @Override
    public void executeDelivery(Consumer<JobProgressMessage> progressCallback) {
        Consumer<JobProgressMessage> callback = progressCallback != null ? progressCallback : message -> {};
        if (isRunning) {
            callback.accept(JobProgressMessage.warning(PLATFORM, "任务已在运行中"));
            return;
        }

        boolean monitoringPaused = false;
        try {
            callback.accept(JobProgressMessage.info(PLATFORM, "检查浏览器状态..."));
            playwrightManager.ensureReady();

            Page page = playwrightManager.getZhilianPage();
            if (page == null) {
                callback.accept(JobProgressMessage.error(PLATFORM, "智联招聘页面未初始化"));
                return;
            }
            if (!playwrightManager.isLoggedIn(PLATFORM)) {
                callback.accept(JobProgressMessage.error(PLATFORM, "请先登录智联招聘"));
                return;
            }

            isRunning = true;
            shouldStop = false;
            playwrightManager.pauseZhilianMonitoring();
            monitoringPaused = true;

            ZhilianConfig config = configService.getZhilianConfig();
            callback.accept(JobProgressMessage.info(PLATFORM, "配置加载成功"));
            callback.accept(JobProgressMessage.info(PLATFORM, "开始投递任务..."));

            ZhiLian.ProgressCallback zhilianCallback = new ZhiLian.ProgressCallback() {
                @Override
                public void accept(String message, Integer current, Integer total) {
                    if (current != null && total != null) {
                        callback.accept(JobProgressMessage.progress(PLATFORM, message, current, total));
                    } else {
                        callback.accept(JobProgressMessage.info(PLATFORM, message));
                    }
                }

                @Override
                public void accept(String type, String message, Integer current, Integer total) {
                    String safeType = type == null ? "info" : type;
                    switch (safeType) {
                        case "warning" -> callback.accept(JobProgressMessage.warning(PLATFORM, message));
                        case "error" -> callback.accept(JobProgressMessage.error(PLATFORM, message));
                        case "success" -> callback.accept(JobProgressMessage.success(PLATFORM, message));
                        case "progress" -> callback.accept(JobProgressMessage.progress(PLATFORM, message,
                                current == null ? 0 : current, total == null ? 0 : total));
                        default -> accept(message, current, total);
                    }
                }
            };

            ZhiLian zhilian = zhilianProvider.getObject();
            zhilian.setPage(page);
            zhilian.setConfig(config);
            zhilian.setProgressCallback(zhilianCallback);
            zhilian.setShouldStopCallback(this::shouldStop);

            int deliveredCount = playwrightManager.callOnPlaywright(() -> {
                zhilian.prepare();
                return zhilian.execute();
            });

            if (zhilian.isLoginInvalid()) {
                callback.accept(JobProgressMessage.error(PLATFORM, "智联招聘登录已失效，投递任务已终止，请重新登录"));
            } else if (zhilian.isReachedDailyLimit()) {
                callback.accept(JobProgressMessage.warning(PLATFORM, "今日智联投递已达上限，任务已停止"));
            } else if (shouldStop) {
                callback.accept(JobProgressMessage.warning(PLATFORM, "投递任务已停止"));
            } else {
                callback.accept(JobProgressMessage.success(PLATFORM,
                        String.format("投递任务完成，共投递%d个职位", deliveredCount)));
            }
        } catch (Exception e) {
            log.error("智联招聘投递任务执行失败", e);
            callback.accept(JobProgressMessage.error(PLATFORM, "投递失败: " + e.getMessage()));
        } finally {
            isRunning = false;
            shouldStop = false;
            if (monitoringPaused) {
                try {
                    playwrightManager.resumeZhilianMonitoring();
                } catch (Exception ignored) {}
            }
        }
    }

    @Override
    public void stopDelivery() {
        log.info("收到停止智联招聘投递任务的请求（当前isRunning={}）", isRunning);
        shouldStop = true;
    }

    @Override
    public Map<String, Object> getStatus() {
        Map<String, Object> status = new HashMap<>();
        status.put("platform", PLATFORM);
        status.put("isRunning", isRunning);
        status.put("stopping", isRunning && shouldStop);
        status.put("isLoggedIn", playwrightManager.isLoggedIn(PLATFORM));
        return status;
    }

    @Override
    public String getPlatformName() {
        return PLATFORM;
    }

    @Override
    public boolean isRunning() {
        return isRunning;
    }

    public boolean shouldStop() {
        return shouldStop;
    }
}
