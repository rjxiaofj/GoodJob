// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.application.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis Mapper配置
 * 扫描 com.goodjob.application.mapper 包下的所有 Mapper接口
 */
@Configuration
@MapperScan("com.goodjob.application.mapper")
public class DataMapperConfig {
}
