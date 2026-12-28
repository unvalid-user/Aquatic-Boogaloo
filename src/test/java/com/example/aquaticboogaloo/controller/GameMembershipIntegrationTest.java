package com.example.aquaticboogaloo.controller;

import com.example.aquaticboogaloo.entity.User;
import com.example.aquaticboogaloo.util.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class GameMembershipIntegrationTest extends IntegrationTest {
    private static final String GAMES = "/api/v1/games";
    private static final String MANAGEMENT = "/api/v1/management/games/{gameId}";
    private static final String REQUESTS = "/api/v1/management/join-requests/{requestId}";
    private static final String PASSWORD_GAME = """
            {"title":"Reef","password":"coral","requestToJoin":false}
            """;
    private static final String APPROVAL_GAME = """
            {"title":"Lagoon","requestToJoin":true}
            """;

    private User host;
    private User applicant;

    @BeforeEach
    void createUsers() {
        host = user("host");
        applicant = user("applicant");
    }

    @Test
    void guestCanSeePasswordRequirementButNoSecretOrPersonalGames() throws Exception {
        long gameId = createGame(PASSWORD_GAME);

        mvc.perform(get(GAMES + "/{id}", gameId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Reef"))
                .andExpect(jsonPath("$.requiresPasswordToJoin").value(true))
                .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.passwordHash").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.joinedByCurrentUser").value(false))
                .andExpect(jsonPath("$.playersCount").value(0));
        mvc.perform(get(GAMES + "/mine")).andExpect(status().isUnauthorized());
    }

    @Test
    void correctPasswordCreatesOnePlayerAndDuplicateJoinIsRejected() throws Exception {
        long gameId = createGame(PASSWORD_GAME);
        String password = """
                {"password":"coral"}
                """;
        mvc.perform(join(gameId, password))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("JOINED"))
                .andExpect(jsonPath("$.playerId").isNumber())
                .andExpect(jsonPath("$.joinRequestId").doesNotExist());
        flushAndClear();

        mvc.perform(get(GAMES + "/{id}", gameId).with(as(applicant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.joinedByCurrentUser").value(true))
                .andExpect(jsonPath("$.playersCount").value(1));
        mvc.perform(join(gameId, password)).andExpect(status().isConflict());
    }

    @Test
    void personalListsDistinguishPlayingFromModerating() throws Exception {
        long playing = createGame(PASSWORD_GAME);
        long moderating = createGame(APPROVAL_GAME);
        mvc.perform(join(playing, "{\"password\":\"coral\"}")).andExpect(status().isOk());
        mvc.perform(patch(MANAGEMENT + "/moderators", moderating).with(as(host)).with(csrf())
                        .param("userId", applicant.getId().toString()))
                .andExpect(status().isOk());
        flushAndClear();

        mvc.perform(get(GAMES + "/mine").with(as(applicant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(playing));
        mvc.perform(get("/api/v1/management/games").with(as(applicant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(moderating));
    }

    @Test
    void wrongPasswordLeavesTheApplicantOutsideTheGame() throws Exception {
        long gameId = createGame(PASSWORD_GAME);
        mvc.perform(join(gameId, "{\"password\":\"wrong\"}")).andExpect(status().isBadRequest());
        mvc.perform(get(GAMES + "/{id}/me", gameId).with(as(applicant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.player").doesNotExist())
                .andExpect(jsonPath("$.joinRequestStatus").doesNotExist());
    }

    @Test
    void moderatorAppointedByHostCanApproveRequestsButCannotDeleteGame() throws Exception {
        long gameId = createGame(APPROVAL_GAME);
        User moderator = user("moderator");
        mvc.perform(patch(MANAGEMENT + "/moderators", gameId).with(as(host)).with(csrf())
                        .param("userId", moderator.getId().toString()))
                .andExpect(status().isOk());
        long requestId = submitRequest(gameId);

        mvc.perform(patch(REQUESTS + "/approve", requestId).with(as(moderator)).with(csrf()))
                .andExpect(status().isOk());
        flushAndClear();
        mvc.perform(get(GAMES + "/{id}/me", gameId).with(as(applicant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.player.user.id").value(applicant.getId()))
                .andExpect(jsonPath("$.player.gameId").value(gameId))
                .andExpect(jsonPath("$.joinRequestStatus").doesNotExist());
        mvc.perform(delete(MANAGEMENT, gameId).with(as(moderator)).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void hostRejectionIsVisibleToApplicantAndDoesNotCreatePlayer() throws Exception {
        long gameId = createGame(APPROVAL_GAME);
        long requestId = submitRequest(gameId);
        mvc.perform(patch(REQUESTS + "/reject", requestId).with(as(host)).with(csrf()))
                .andExpect(status().isOk());
        flushAndClear();

        mvc.perform(get(GAMES + "/{id}/me", gameId).with(as(applicant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.joinRequestStatus").value("DENIED"))
                .andExpect(jsonPath("$.player").doesNotExist());
        mvc.perform(get(REQUESTS, requestId).with(as(host)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rejectedBy.id").value(host.getId()));
    }

    @Test
    void applicantCannotRepeatOrApproveOwnPendingRequest() throws Exception {
        long gameId = createGame(APPROVAL_GAME);
        long requestId = submitRequest(gameId);
        mvc.perform(join(gameId, "{}")).andExpect(status().isConflict());
        mvc.perform(patch(REQUESTS + "/approve", requestId).with(as(applicant)).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(get(GAMES + "/{id}/me", gameId).with(as(applicant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.joinRequestStatus").value("PENDING"))
                .andExpect(jsonPath("$.player").doesNotExist());
    }

    private long createGame(String body) throws Exception {
        String response = mvc.perform(post(GAMES).with(as(host)).with(csrf())
                        .contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        flushAndClear();
        return JsonPath.<Number>read(response, "$.id").longValue();
    }

    private MockHttpServletRequestBuilder join(long gameId, String body) {
        return post(GAMES + "/{id}/join", gameId).with(as(applicant)).with(csrf())
                .contentType(APPLICATION_JSON).content(body);
    }

    private long submitRequest(long gameId) throws Exception {
        String response = mvc.perform(join(gameId, "{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.playerId").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        flushAndClear();
        return JsonPath.<Number>read(response, "$.joinRequestId").longValue();
    }
}
