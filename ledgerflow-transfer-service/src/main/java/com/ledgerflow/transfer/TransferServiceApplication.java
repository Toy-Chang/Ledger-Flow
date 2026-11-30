package com.ledgerflow.transfer;

import java.util.TimeZone;
import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Users authenticate at the account service; this service only verifies JWTs, so no UserDetailsService. */
@SpringBootApplication(scanBasePackages = "com.ledgerflow", exclude = UserDetailsServiceAutoConfiguration.class)
@MapperScan(basePackages = {"com.ledgerflow.transfer.mapper", "com.ledgerflow.transfer.reconciliation",
        "com.ledgerflow.messaging.mapper"}, annotationClass = Mapper.class)
@EnableScheduling
public class TransferServiceApplication {
    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(TransferServiceApplication.class, args);
    }
}
