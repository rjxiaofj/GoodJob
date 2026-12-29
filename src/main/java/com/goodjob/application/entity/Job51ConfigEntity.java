// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.application.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("job51_config")
public class Job51ConfigEntity {
    @TableId(type = IdType.AUTO)
    /** 主键ID */
    private Long id;

    /** 搜索关键词（逗号或括号列表，例如 "[Java,后端]" 或 "Java,后端"） */
    private String keywords;

    /** 城市区域（中文名或代码，列表字符串） */
    private String jobArea;

    /** 薪资范围（中文名或代码，列表字符串） */
    private String salary;

    /** 自定义招呼语 / 求职附言（对应数据库列 say_hi） */
    @TableField("say_hi")
    private String sayHi;

    /** 是否启用 AI 生成招呼语（对应数据库列 enable_ai，1=启用，0=关闭） */
    @TableField("enable_ai")
    private Boolean enableAI;

    /** 工作经验要求（列表字符串，与前端字段 experience 对齐） */
    private String experience;

    /** 学历要求（列表字符串，与前端字段 degree 对齐） */
    private String degree;

    /** 行业要求（列表字符串，与前端字段 industry 对齐） */
    private String industry;

    /** 公司规模要求（列表字符串，与前端字段 scale 对齐） */
    private String scale;

    /** 期望薪资区间（如 "10-25"，单位 K/月，对应数据库列 expected_salary） */
    @TableField("expected_salary")
    private String expectedSalary;

    /** 公司黑名单（列表字符串，对应数据库列 black_companies） */
    @TableField("black_companies")
    private String blackCompanies;

    /** HR 黑名单（列表字符串，对应数据库列 black_recruiters） */
    @TableField("black_recruiters")
    private String blackRecruiters;

    /** 岗位黑名单（列表字符串，对应数据库列 black_jobs） */
    @TableField("black_jobs")
    private String blackJobs;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间 */
    private LocalDateTime updatedAt;
}