package com.nexaops.backend.documents;

import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "nexaops.documents.workers.enabled", havingValue = "true", matchIfMissing = true)
public class DocumentProcessingSchedulingConfiguration { }
