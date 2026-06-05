package com.mutex.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaConfig {
    public static final String TOPIC_TERMINAL_OUTPUT = "terminal.output";
    public static final String TOPIC_CODE_EXECUTION = "code.execution";
    public static final String TOPIC_EXECUTION_RESULT = "execution.result";
    public static final String TOPIC_RECORDING_CHUNK = "recording.chunk";
    public static final String TOPIC_OTP_EMAIL = "otp.email";

    @Bean
    public NewTopic terminalOutputTopic() {
        return TopicBuilder.name(TOPIC_TERMINAL_OUTPUT).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic codeExecutionTopic() {
        return TopicBuilder.name(TOPIC_CODE_EXECUTION).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic executionResultTopic() {
        return TopicBuilder.name(TOPIC_EXECUTION_RESULT).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic recordingChunkTopic() {
        return TopicBuilder.name(TOPIC_RECORDING_CHUNK).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic otpEmailTopic() {
        return TopicBuilder.name(TOPIC_OTP_EMAIL).partitions(1).replicas(1).build();
    }
}
