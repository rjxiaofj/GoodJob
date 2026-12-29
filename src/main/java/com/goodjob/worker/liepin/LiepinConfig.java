// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.liepin;

import lombok.Data;

import java.util.List;

/**
 */
@Data
public class LiepinConfig {
    /**
     * 搜索关键词列表
     */
    private List<String> keywords;

    /**
     * 城市编码
     */
    private String cityCode;

    /**
     * 城市中文名（用于本地城市兜底过滤，如「福州」）
     */
    private String cityName;

    /**
     * 薪资范围
     */
    private String salary;

    /**
     * 自定义招呼语（未开启AI或AI失败时使用）
     */
    private String sayHi;

    /**
     * 是否启用AI生成个性化招呼语
     */
    private Boolean enableAI;

    /**
     * 工作经验筛选（逗号分隔，如「1-3年,3-5年」）
     */
    private String experience;

    /**
     * 学历要求筛选（逗号分隔，如「本科,硕士」）
     */
    private String degree;

    /**
     * 公司行业筛选（逗号分隔）
     */
    private String industry;

    /**
     * 公司规模筛选（逗号分隔，如「100-499人」）
     */
    private String scale;

    /**
     * 期望薪资区间（单位 K/月，如「10-25」）
     */
    private String expectedSalary;

    /**
     * 公司黑名单（逗号分隔）
     */
    private String blackCompanies;

    /**
     * HR 黑名单（逗号分隔，匹配 HR 姓名/职位）
     */
    private String blackRecruiters;

    /**
     * 岗位黑名单（逗号分隔）
     */
    private String blackJobs;

}
