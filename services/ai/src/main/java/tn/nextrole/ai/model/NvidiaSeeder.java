package tn.nextrole.ai.model;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.ai.AiProperties;
import tn.nextrole.platform.db.Rls;

/**
 * At the first start, when no provider exists yet: the free NVIDIA endpoint from .env, its models
 * in the order of NVIDIA_MODEL, and the default chain. After that the admin decides (S18).
 */
@Component
class NvidiaSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(NvidiaSeeder.class);

    private final Catalog catalog;
    private final SecretBox box;
    private final Rls rls;
    private final TransactionTemplate tx;
    private final AiProperties properties;

    NvidiaSeeder(Catalog catalog, SecretBox box, Rls rls, TransactionTemplate tx, AiProperties properties) {
        this.catalog = catalog;
        this.box = box;
        this.rls = rls;
        this.tx = tx;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        AiProperties.Nvidia nvidia = properties.nvidia();
        if (nvidia.apiKey() == null || nvidia.apiKey().isBlank() || nvidia.modelList().isEmpty()) {
            return;
        }
        rls.asSystem(() -> tx.executeWithoutResult(status -> {
            if (!catalog.providers().isEmpty()) {
                return;
            }
            UUID id = catalog.insertProvider(UUID.randomUUID(), "NVIDIA", nvidia.baseUrl().replaceAll("/+$", ""));
            catalog.setKey(id, box.seal(nvidia.apiKey().strip(), id), SecretBox.hint(nvidia.apiKey().strip()));
            List<UUID> chain = new ArrayList<>();
            for (String model : nvidia.modelList()) {
                chain.add(catalog.insertModel(id, model, BigDecimal.ZERO, BigDecimal.ZERO));
            }
            catalog.setChain(Tasks.DEFAULT, chain);
            log.info("Added the NVIDIA provider with {} model(s)", chain.size());
        }));
    }
}
