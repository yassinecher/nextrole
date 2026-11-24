package tn.nextrole.ai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/** The AI gateway of nextrole: every model call of coach and career goes through here. */
@SpringBootApplication
@EnableConfigurationProperties(AiProperties.class)
public class AiApplication {

    public static final String AUDIENCE = "ai";

    public static void main(String[] args) {
        SpringApplication.run(AiApplication.class, args);
    }
}
