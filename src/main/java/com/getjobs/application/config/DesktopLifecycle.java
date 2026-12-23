package com.getjobs.application.config;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** The desktop parent owns stdin; EOF or a shutdown line closes its child cleanly. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "getjobs.desktop", havingValue = "true")
public class DesktopLifecycle implements ApplicationRunner {
    private final ConfigurableApplicationContext context;

    public DesktopLifecycle(ConfigurableApplicationContext context) {
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        Thread listener = new Thread(() -> {
            try {
                BufferedReader input = new BufferedReader(new InputStreamReader(System.in));
                String line;
                while ((line = input.readLine()) != null) {
                    if ("shutdown".equals(line)) break;
                }
            } catch (Exception ignored) {
                // A broken parent pipe has the same lifecycle meaning as EOF.
            }
            System.exit(SpringApplication.exit(context));
        }, "desktop-lifecycle");
        listener.setDaemon(true);
        listener.start();
    }
}
