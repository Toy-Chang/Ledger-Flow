package com.ledgerflow.common.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(LedgerFlowSecurityProperties.class)
public class CommonWebConfig {
}
