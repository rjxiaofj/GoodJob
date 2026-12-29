// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.job51;

import com.goodjob.worker.utils.JobUtils;
import lombok.Data;
import lombok.SneakyThrows;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 前程无忧自动投递简历
 */
@Data
public class Job51Config {


    /**
     * 搜索关键词列表
     */
    private List<String> keywords;

    /**
     * 城市编码
     */
    private List<String> jobArea;

    /**
     * 城市中文名（用于本地城市兜底过滤，如「福州」）
     */
    private List<String> cityNames;

    /**
     * 薪资范围
     */
    private List<String> salary;

    /**
     * 自定义招呼语 / 求职附言（未开启 AI 或 AI 失败时使用）
     */
    private String sayHi;

    /**
     * 是否启用 AI 生成个性化招呼语
     */
    private Boolean enableAI;

    /**
     * 工作经验要求列表（如：1-3年、3-5年、5-10年）
     */
    private List<String> experience;

    /**
     * 学历要求列表（如：大专、本科、硕士、博士）
     */
    private List<String> degree;

    /**
     * 行业要求列表（如：互联网/电子商务）
     */
    private List<String> industry;

    /**
     * 公司规模要求列表（如：1000-5000人）
     */
    private List<String> scale;

    /**
     * 期望薪资区间（如 "10-25"，单位 K/月）
     */
    private String expectedSalary;

    /**
     * 公司黑名单列表
     */
    private List<String> blackCompanies;

    /**
     * HR 姓名/称呼黑名单列表
     */
    private List<String> blackRecruiters;

    /**
     * 岗位名称黑名单列表
     */
    private List<String> blackJobs;


    // 注意：已改为在 Job51JobService 中通过 ConfigService 构建配置
    // 保留空的 init 以兼容旧调用，但建议不要再使用
    @SneakyThrows
    public static Job51Config init() {
        throw new UnsupportedOperationException("请在 Job51JobService 中通过 ConfigService 构建配置");
    }

}
