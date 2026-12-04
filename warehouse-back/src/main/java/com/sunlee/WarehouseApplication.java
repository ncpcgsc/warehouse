package com.sunlee;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Configuration;

/**
 * @author sunlee
 */
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@SpringBootApplication
@MapperScan(basePackages = {"com.sunlee.*.mapper"})
@EnableScheduling
public class WarehouseApplication {

	public static void main(String[] args) {
		SpringApplication.run(WarehouseApplication.class, args);
	}

	// v1.5.3: 删除手工 MultipartConfigElement Bean——它与 application.yml 的
	// spring.servlet.multipart（10MB/20MB）互相矛盾，且 Bean 优先级更高使 yml 沦为死配置。
	// 统一走 yml 单一口径（图片上传 10MB 足够，批量导入走 JSON 不受影响）。

}
