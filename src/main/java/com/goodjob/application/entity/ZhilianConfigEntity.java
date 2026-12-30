// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.application.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("zhilian_config")
public class ZhilianConfigEntity {
    @TableId(type = IdType.AUTO)
    /** 主键ID */
    private Long id;

    /** 搜索关键词（逗号或括号列表，例如 "[Java,后端]" 或 "Java,后端"） */
    private String keywords;

    /** 城市（中文名或代码，单值） */
    private String cityCode;

    /** 薪资范围（中文名或代码，单值） */
    private String salary;

    /** 工作经验筛选（逗号分隔，如「1-3年,3-5年」） */
    @TableField("experience")
    private String experience;

    /** 学历要求筛选（逗号分隔，如「本科,硕士」） */
    @TableField("degree")
    private String degree;

    /** 公司行业筛选（逗号分隔） */
    @TableField("industry")
    private String industry;

    /** 公司规模筛选（逗号分隔，如「100-499人」） */
    @TableField("scale")
    private String scale;

    /** 期望薪资区间（单位 K/月，如「10-25」） */
    @TableField("expected_salary")
    private String expectedSalary;

    /** 公司黑名单（逗号分隔） */
    @TableField("black_companies")
    private String blackCompanies;

    /** HR 黑名单（逗号分隔，匹配 HR 姓名/职位） */
    @TableField("black_recruiters")
    private String blackRecruiters;

    /** 岗位黑名单（逗号分隔） */
    @TableField("black_jobs")
    private String blackJobs;

    /** 自定义招呼语 / 求职附言 */
    @TableField("say_hi")
    private String sayHi;

    /** 是否启用 AI 生成个性化招呼语 */
    @TableField("enable_ai")
    private Boolean enableAI;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间 */
    private LocalDateTime updatedAt;
}
