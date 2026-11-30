package com.ledgerflow.account.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerflow.account.service.TransferPostingService;
import com.ledgerflow.common.event.TransferCommandEvent;
import com.ledgerflow.messaging.consume.MessageHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class TransferCommandHandler implements MessageHandler {
    public static final String CONSUMER_GROUP = "ledgerflow-account-transfer-command";

    private final ObjectMapper objectMapper;
    private final TransferPostingService postingService;

    @Override
    public void handle(String payload) throws Exception {
        postingService.post(objectMapper.readValue(payload, TransferCommandEvent.class));
    }
}
