package com.prism.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prism.config.DataLoader;
import com.prism.gateway.AdminService;
import com.prism.gateway.PrismGateway;
import com.prism.store.JdbcGatewayStore;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the framework-free gateway into Spring. */
@Configuration
public class PrismConfiguration {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public JdbcGatewayStore gatewayStore(DataSource dataSource) {
        JdbcGatewayStore store = new JdbcGatewayStore(dataSource);
        store.initSchema();
        return store;
    }

    @Bean
    public PrismGateway prismGateway(PrismProperties props, JdbcGatewayStore store, ObjectMapper mapper, Clock clock)
            throws IOException {
        PrismGateway.Settings settings = new PrismGateway.Settings(
                DataLoader.resolveDataDir(props.dataDir()),
                props.upstreamTimeoutMs() == null || props.upstreamTimeoutMs() <= 0 ? null : props.upstreamTimeoutMs(),
                Duration.ofMillis(props.streamIdleTimeoutMs()),
                Duration.ofHours(props.cacheTtlHours()),
                props.cacheMaxEntriesPerKey(),
                props.cacheReplayDelayMs(),
                System.getenv());
        return new PrismGateway(settings, store, mapper, clock);
    }

    @Bean
    public AdminService adminService(PrismGateway gateway, Clock clock) {
        return new AdminService(gateway, clock);
    }
}
