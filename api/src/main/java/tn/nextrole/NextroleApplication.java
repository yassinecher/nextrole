package tn.nextrole;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.modulith.Modulithic;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * nextrole: one deployable, split into modules (Spring Modulith). Each direct sub-package is a module
 * with its own Postgres schema; modules call each other only through their public package or events.
 */
@Modulithic(systemName = "nextrole", sharedModules = "platform")
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableAsync
@EnableScheduling
public class NextroleApplication {

    public static void main(String[] args) {
        SpringApplication.run(NextroleApplication.class, args);
    }
}
