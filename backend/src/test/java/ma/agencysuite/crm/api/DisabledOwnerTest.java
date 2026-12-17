package ma.agencysuite.crm.api;

import static ma.agencysuite.TestTokens.agency;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.crm.RequestApi;
import ma.agencysuite.iam.IamTestData;
import ma.agencysuite.iam.domain.UserStatus;
import ma.agencysuite.platform.PlatformTestData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Un membre desactive ne peut pas etre choisi comme responsable d'un client ni d'une demande ; une fiche qui l'a deja
 * reste lisible et modifiable.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class DisabledOwnerTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private IamTestData iam;

    private final String suffix = PlatformTestData.randomSuffix();
    private RequestApi requests;
    private CrmApi customers;
    private UUID agencyA;

    @BeforeEach
    void createAgency() {
        requests = new RequestApi(mvc);
        customers = new CrmApi(mvc);
        agencyA = data.createAgency("diso-a-" + suffix);
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void aDisabledMemberCannotBeChosenAsTheOwnerOfACustomer() throws Exception {
        UUID disabled = iam.userId(agencyA, iam.createUser(agencyA, UserStatus.DISABLED, "SALES"));
        Map<String, Object> company = CrmApi.company("Atlas Pharma Test");

        customers.expectProblem(customers.create(agency(agencyA), RequestApi.with(company, "ownerUserId", disabled)),
                400, "invalid-owner");
        customers.list(agency(agencyA), "").andExpect(jsonPath("$.totalElements").value(0));

        UUID id = customers.createOk(agency(agencyA), company);
        customers.expectProblem(
                customers.update(agency(agencyA), id, 0, RequestApi.with(company, "ownerUserId", disabled)), 400,
                "invalid-owner");
        customers.get(agency(agencyA), id).andExpect(jsonPath("$.version").value(0));
    }

    @Test
    void aCustomerWhoseOwnerWasDisabledStaysReadableAndEditable() throws Exception {
        String sub = iam.createUser(agencyA, UserStatus.ACTIVE, "SALES");
        UUID owner = iam.userId(agencyA, sub);
        Map<String, Object> company = RequestApi.with(CrmApi.company("Atlas Pharma Test"), "ownerUserId", owner);
        UUID id = customers.createOk(agency(agencyA), company);

        iam.disableUser(agencyA, sub);

        customers.get(agency(agencyA), id).andExpect(status().isOk());
        customers.update(agency(agencyA), id, 0, RequestApi.with(company, "city", "Rabat"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ownerUserId").value(owner.toString()));
    }

    @Test
    void aDisabledMemberCannotBeChosenAsTheOwnerOfARequestButTheCurrentOneIsKept() throws Exception {
        UUID atlas = customers.createOk(agency(agencyA), CrmApi.company("Atlas Pharma Test"));
        String sub = iam.createUser(agencyA, UserStatus.ACTIVE, "SALES");
        UUID owner = iam.userId(agencyA, sub);
        UUID disabled = iam.userId(agencyA, iam.createUser(agencyA, UserStatus.DISABLED, "SALES"));
        Map<String, Object> request = RequestApi.with(RequestApi.request(atlas, "PHONE"), "ownerUserId", owner);

        customers.expectProblem(
                requests.create(agency(agencyA), RequestApi.with(request, "ownerUserId", disabled)), 400,
                "invalid-owner");
        UUID id = requests.createOk(agency(agencyA), request);
        iam.disableUser(agencyA, sub);

        requests.get(agency(agencyA), id).andExpect(status().isOk());
        requests.update(agency(agencyA), id, 0, RequestApi.with(request, "destination", "Marrakech"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ownerUserId").value(owner.toString()));
        customers.expectProblem(
                requests.update(agency(agencyA), id, 1, RequestApi.with(request, "ownerUserId", disabled)), 400,
                "invalid-owner");
    }
}
