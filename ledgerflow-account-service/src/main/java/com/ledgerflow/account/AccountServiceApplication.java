package com.ledgerflow.account;

import java.util.TimeZone;
import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = "com.ledgerflow")
@MapperScan(basePackages = {"com.ledgerflow.account.mapper", "com.ledgerflow.messaging.mapper"}, annotationClass = Mapper.class)
@EnableScheduling
public class AccountServiceApplication {
    public static void main(String[] args) {
        // All DATETIME columns hold UTC; business dates are derived explicitly in the configured business zone.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(AccountServiceApplication.class, args);
    }
}
