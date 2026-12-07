package ma.agencysuite.supplier.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.supplier.SupplierApi.rate;
import static ma.agencysuite.supplier.SupplierApi.room;
import static ma.agencysuite.supplier.SupplierApi.supplier;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.supplier.SupplierApi;
import ma.agencysuite.supplier.infrastructure.RateRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Course entre deux ecritures qui aurait echappe au verrou de la prestation : le controle
 * applicatif ne voit pas le tarif en conflit (simule en lui faisant lire une liste vide, une seule
 * fois), la contrainte d'exclusion de la base (V11) refuse l'ecriture, et la reponse est la meme
 * que pour le controle applicatif : 409 rate-overlap avec le tarif en conflit, jamais 500.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RateOverlapRaceTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private EntityManager entityManager;
    @MockitoSpyBean
    private RateRepository rates;

    private final String suffix = PlatformTestData.randomSuffix();
    private SupplierApi api;
    private UUID agencyId;
    private UUID room;
    private UUID winter;

    @BeforeEach
    void createCatalog() throws Exception {
        api = new SupplierApi(mvc);
        agencyId = data.createAgency("race-" + suffix);
        UUID riad = api.createSupplierOk(agency(agencyId), supplier("RIAD", "Riad Atlas Test"));
        room = api.createProductOk(agency(agencyId), riad, room("Chambre double"));
        winter = api.createRateOk(agency(agencyId), room, rate("DOUBLE", "2027-01-01", "2027-06-30", "95", null));
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    /**
     * Le controle applicatif ne voit rien la premiere fois ; ensuite (recherche du conflit apres le refus
     * de la base), la vraie requete. Un depot Spring Data espionne delegue a l'original et ne sait pas
     * « appeler la vraie methode » : la vraie requete est lue par un second depot, construit sur le meme
     * gestionnaire d'entites (meme session, meme agence).
     */
    private void blindApplicationCheckOnce() {
        RateRepository real = new JpaRepositoryFactory(entityManager).getRepository(RateRepository.class);
        AtomicInteger calls = new AtomicInteger();
        doAnswer(invocation -> calls.getAndIncrement() == 0
                ? List.of()
                : real.findOverlapping(invocation.getArgument(0), invocation.getArgument(1),
                        invocation.getArgument(2), invocation.getArgument(3), invocation.getArgument(4)))
                .when(rates).findOverlapping(any(), any(), any(), any(), any());
    }

    @Test
    void aCreationRefusedByTheDatabaseAnswersRateOverlapWithTheConflictingRate() throws Exception {
        blindApplicationCheckOnce();

        api.createRate(agency(agencyId), room, rate("DOUBLE", "2027-06-15", "2027-07-15", "110", null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:rate-overlap"))
                .andExpect(jsonPath("$.title").value("Périodes de tarifs qui se chevauchent"))
                .andExpect(jsonPath("$.conflictingRateId").value(winter.toString()))
                .andExpect(jsonPath("$.validFrom").value("2027-01-01"))
                .andExpect(jsonPath("$.validTo").value("2027-06-30"));

        // Rien n'a ete ecrit.
        api.listRates(agency(agencyId), room).andExpect(jsonPath("$[*].id").value(contains(winter.toString())));
    }

    @Test
    void anUpdateRefusedByTheDatabaseAnswersRateOverlapAndKeepsThePeriod() throws Exception {
        UUID summer = api.createRateOk(agency(agencyId), room, rate("DOUBLE", "2027-07-01", "2027-12-31", "120", null));
        blindApplicationCheckOnce();

        api.updateRate(agency(agencyId), room, summer, 0, rate("DOUBLE", "2027-06-15", "2027-12-31", "120", null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:rate-overlap"))
                .andExpect(jsonPath("$.conflictingRateId").value(winter.toString()));

        api.listRates(agency(agencyId), room, "on", "2027-06-20")
                .andExpect(jsonPath("$[*].id").value(contains(winter.toString())));
    }

    @Test
    void aRestorationRefusedByTheDatabaseAnswersRateOverlapAndKeepsTheRateArchived() throws Exception {
        api.archiveRate(agency(agencyId), room, winter).andExpect(status().isOk());
        UUID replacement = api.createRateOk(agency(agencyId), room,
                rate("DOUBLE", "2027-01-01", "2027-06-30", "97", null));
        blindApplicationCheckOnce();

        api.restoreRate(agency(agencyId), room, winter)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:rate-overlap"))
                .andExpect(jsonPath("$.conflictingRateId").value(replacement.toString()));

        api.listRates(agency(agencyId), room, "archived", "true")
                .andExpect(jsonPath("$[*].id").value(contains(winter.toString())));
    }
}
