// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.utils;

import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 线程休眠工具。
 * <p>
 * 这里原来还有一整套独立的浏览器初始化（launch + newContext + 伪造 UA + addInitScript 注入 stealth 脚本），
 * 那是迁到 patchright 之前的旧方案，全部是反检测的泄漏点，已删除。
 * 浏览器统一由 {@link com.goodjob.worker.manager.PlaywrightManager} 管理，不要在这里再起一个。
 */
@Slf4j
public class PlaywrightUtil {

    /**
     * 等待指定时间（秒）
     *
     * @param seconds 等待的秒数
     */
    public static void sleep(int seconds) {
        try {
            TimeUnit.SECONDS.sleep(seconds);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("Sleep被中断", e);
        }
    }

    /**
     * 可被停止标志打断的休眠（秒）。
     * 每 200ms 分片休眠一次，每次醒来检查是否收到停止请求，避免长休眠把停止响应拖慢。
     *
     * @param seconds    需要休眠的秒数
     * @param shouldStop 停止判断回调，返回 true 表示应立即结束休眠
     * @return true 表示休眠被停止请求或线程中断打断；false 表示完整睡完
     */
    public static boolean sleepInterruptible(int seconds, Supplier<Boolean> shouldStop) {
        return sleepMillisInterruptible(seconds * 1000L, shouldStop);
    }

    /**
     * 可被停止标志打断的休眠（毫秒）。
     * 每 200ms 分片休眠一次，每次醒来检查是否收到停止请求，避免长休眠把停止响应拖慢。
     *
     * @param millis     需要休眠的毫秒数
     * @param shouldStop 停止判断回调，返回 true 表示应立即结束休眠
     * @return true 表示休眠被停止请求或线程中断打断；false 表示完整睡完
     */
    public static boolean sleepMillisInterruptible(long millis, Supplier<Boolean> shouldStop) {
        if (millis <= 0) {
            return shouldStop != null && Boolean.TRUE.equals(shouldStop.get());
        }
        long deadline = System.currentTimeMillis() + millis;
        while (true) {
            // 先检查一次停止标志，避免已请求停止时还白等一个分片
            if (shouldStop != null && Boolean.TRUE.equals(shouldStop.get())) {
                return true;
            }
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) {
                return false;
            }
            // 每次最多休眠 200ms，保证停止指令的响应延迟可控
            long slice = Math.min(200L, remaining);
            try {
                Thread.sleep(slice);
            } catch (InterruptedException e) {
                // 线程被中断视为需要立即停止，并保留中断标记
                Thread.currentThread().interrupt();
                return true;
            }
        }
    }
}
