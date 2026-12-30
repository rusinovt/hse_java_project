package kz.logisticonly.account;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AdminBootstrap {
    @Bean
    ApplicationRunner bootstrapAdmin(Accounts accounts, @Value("${app.admin-email}") String email,
                                     @Value("${app.admin-password}") String password) {
        return args -> accounts.bootstrap(email, password);
    }
}
