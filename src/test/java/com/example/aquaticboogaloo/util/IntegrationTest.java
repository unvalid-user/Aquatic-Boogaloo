package com.example.aquaticboogaloo.util;

import com.example.aquaticboogaloo.entity.Game;
import com.example.aquaticboogaloo.entity.User;
import com.example.aquaticboogaloo.security.OAuth2UserPrincipal;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "spring.security.oauth2.client.registration.discord.client-id=test",
        "spring.security.oauth2.client.registration.discord.client-secret=test"
})
@AutoConfigureMockMvc
@TestPropertySource("classpath:database-postgres.properties")
@Transactional
public abstract class IntegrationTest {
    @Autowired
    protected MockMvc mvc;

    @PersistenceContext
    protected EntityManager entityManager;

    protected User user(String name) {
        User user = new User(name);
        user.setUsername(name);
        entityManager.persist(user);
        return user;
    }

    protected RequestPostProcessor as(User user) {
        var attributes = Map.<String, Object>of("id", user.getDiscordUserId());
        return oauth2Login().oauth2User(new OAuth2UserPrincipal(user, List.of(), attributes, "id"));
    }

    protected void persistAndClear(Game game) {
        entityManager.persist(game);
        flushAndClear();
    }

    // Make the next read see persisted state, including changes made by bulk JPQL updates.
    protected void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }
}
