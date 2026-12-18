package ma.agencysuite.dataexchange.api;

import static ma.agencysuite.TestTokens.agency;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import ma.agencysuite.dataexchange.infrastructure.ExportGate;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Limite de lignes de l'export. La limite reelle est de 10 000 ; ici elle est ramenee a 3 pour ne pas creer 10 001
 * fiches (la valeur par defaut est controlee par {@code ExportGateTest}). Meme mecanisme dans les quatre listes.
 */
@FilesTest
@TestPropertySource(properties = "agencysuite.exports.max-rows=3")
class ExportLimitApiTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private MessageSource messages;
    @Autowired
    private ExportGate gate;

    private final String suffix = PlatformTestData.randomSuffix();
    private UUID agencyA;

    @BeforeEach
    void createAgency() {
        FakeClamd.clean();
        agencyA = data.createAgency("exl-a-" + suffix);
    }

    @AfterEach
    void cleanUp() {
        FakeClamd.clean();
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void oneRowOverTheLimitIsRefusedWithTheCountAndAnInvitationToFilterAndIsNotLogged() throws Exception {
        String customerId = null;
        for (int i = 1; i <= 3; i++) {
            customerId = customer("Client " + i);
            supplier("Fournisseur " + i);
            traveler("Voyageur" + i);
            request(customerId, "Destination " + i);
        }
        for (String list : List.of("customers", "travelers", "suppliers", "requests")) {
            mvc.perform(get("/api/v1/exports/" + list).with(agency(agencyA))).andExpect(status().isOk());
        }
        assertThat(entries()).hasSize(4);

        customer("Client 4");
        supplier("Fournisseur 4");
        traveler("Voyageur4");
        request(customerId, "Destination 4");
        for (String list : List.of("customers", "travelers", "suppliers", "requests")) {
            for (String language : List.of("fr", "en", "ar")) {
                Locale locale = Locale.forLanguageTag(language);
                String detail = messages.getMessage("problem.export-too-large.detail", new Object[] {4L, 3}, locale);
                mvc.perform(get("/api/v1/exports/" + list).with(agency(agencyA)).header("Accept-Language", language))
                        .andExpect(status().isUnprocessableContent())
                        .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:export-too-large"))
                        .andExpect(jsonPath("$.rows").value(4))
                        .andExpect(jsonPath("$.maxRows").value(3))
                        .andExpect(jsonPath("$.title").value(
                                messages.getMessage("problem.export-too-large.title", null, locale)))
                        .andExpect(jsonPath("$.detail").value(detail));
            }
        }
        // Un filtre ramene la liste sous la limite
        mvc.perform(get("/api/v1/exports/customers").queryParam("q", "Client 4").with(agency(agencyA)))
                .andExpect(status().isOk());
        // Les refus ne sont pas traces, et la place d'export est rendue
        assertThat(entries()).hasSize(5);
        assertThat(gate.isFree()).isTrue();
    }

    private String customer(String name) throws Exception {
        String body = mvc.perform(post("/api/v1/customers").with(agency(agencyA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"COMPANY\",\"name\":\"" + name + "\",\"confirmDuplicate\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(body, "$.id");
    }

    private void supplier(String name) throws Exception {
        mvc.perform(post("/api/v1/suppliers").with(agency(agencyA)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"HOTEL\",\"name\":\"" + name + "\",\"confirmDuplicate\":true}"))
                .andExpect(status().isCreated());
    }

    private void traveler(String lastName) throws Exception {
        mvc.perform(post("/api/v1/travelers").with(agency(agencyA)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"lastName\":\"" + lastName + "\",\"firstName\":\"Fictif\",\"confirmDuplicate\":true}"))
                .andExpect(status().isCreated());
    }

    private void request(String customerId, String destination) throws Exception {
        mvc.perform(post("/api/v1/requests").with(agency(agencyA)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerId\":\"" + customerId + "\",\"channel\":\"EMAIL\",\"destination\":\""
                        + destination + "\"}"))
                .andExpect(status().isCreated());
    }

    @SuppressWarnings("unchecked")
    private List<String> entries() {
        return (List<String>) TenantContext.callAsPlatform(() -> transaction.execute(s -> entityManager
                .createNativeQuery("SELECT details ->> 'list' FROM audit_log WHERE action = 'DATA_EXPORTED' "
                        + "AND agency_id::text = :id").setParameter("id", agencyA.toString()).getResultList()));
    }
}
