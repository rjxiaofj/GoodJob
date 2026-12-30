// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.zhilian;

import lombok.Data;
import lombok.SneakyThrows;

import java.util.List;

/**
 * 智联招聘运行配置（与 LiepinConfig 字段口径对齐）
 */
@Data
public class ZhilianConfig {
    /** 搜索关键词列表 */
    private List<String> keywords;

    /** 城市编码 */
    private String cityCode;

    /** 城市中文名（用于本地城市兜底过滤，如「福州」） */
    private String cityName;

    /** 薪资范围（智联搜索 URL 参数） */
    private String salary;

    /** 工作经验筛选（逗号分隔，如「1-3年,3-5年」） */
    private String experience;

    /** 学历要求筛选（逗号分隔，如「本科,硕士」） */
    private String degree;

    /** 公司行业筛选（逗号分隔） */
    private String industry;

    /** 公司规模筛选（逗号分隔，如「100-499人」） */
    private String scale;

    /** 期望薪资区间（单位 K/月，如「10-25」） */
    private String expectedSalary;

    /** 公司黑名单（逗号分隔） */
    private String blackCompanies;

    /** HR 黑名单（逗号分隔，匹配 HR 姓名/职位） */
    private String blackRecruiters;

    /** 岗位黑名单（逗号分隔） */
    private String blackJobs;

    /** 自定义招呼语 / 求职附言（未开启 AI 或 AI 失败时使用） */
    private String sayHi;

    /** 是否启用 AI 生成个性化招呼语 */
    private Boolean enableAI;

    // 兼容猎聘（逗号分隔字符串）与 51job（字符串集合）两种设置方式，内部统一存逗号分隔字符串
    public void setExperience(Object value) { this.experience = toCommaText(value); }
    public void setDegree(Object value) { this.degree = toCommaText(value); }
    public void setIndustry(Object value) { this.industry = toCommaText(value); }
    public void setScale(Object value) { this.scale = toCommaText(value); }
    public void setBlackCompanies(Object value) { this.blackCompanies = toCommaText(value); }
    public void setBlackRecruiters(Object value) { this.blackRecruiters = toCommaText(value); }
    public void setBlackJobs(Object value) { this.blackJobs = toCommaText(value); }

    private static String toCommaText(Object value) {
        if (value == null) return null;
        if (value instanceof Iterable<?> iterable) {
            StringBuilder sb = new StringBuilder();
            for (Object item : iterable) {
                if (item == null) continue;
                String s = String.valueOf(item).trim();
                if (s.isEmpty()) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(s);
            }
            return sb.toString();
        }
        return String.valueOf(value);
    }

    @SneakyThrows
    public static ZhilianConfig init() {
        throw new UnsupportedOperationException("请在 ZhilianJobService 中通过 ConfigService 构建配置");
    }
}
