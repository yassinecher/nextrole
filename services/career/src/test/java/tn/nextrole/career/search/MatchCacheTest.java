package tn.nextrole.career.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.apply.Facts;

/** The search reads each offer once (lot F, speed): its score must stay the one of the plain match. */
class MatchCacheTest {

    @Test
    void anOfferReadOnceGivesTheSameMatch() {
        List<String> vocabulary = Facts.vocabulary(List.of("Java", "Spring Boot", "Vermeg Pay", "C#", "Angular"));
        Facts.Terms terms = Facts.terms(vocabulary);
        String candidate = "Java\nSpring Boot\nAngular\nDéveloppé une API de paiement\nKubernetes";
        List<String> targets = List.of("Développeur Java", "Full Stack");
        String[][] offers = {
                {"Développeur Java Spring Boot", "Java, Spring Boot, Docker et Kubernetes. Écrire à rh@example.com ou www.example.com/java"},
                {"Comptable", "Comptabilité et fiscalité."},
                {"Full Stack C# / Angular", "C#, .NET, Angular, SQL Server, Vermeg Pay, JavaScript (pas Java)."},
                {"Java Developer", null},
        };
        for (String[] o : offers) {
            Facts.Match plain = Facts.match(o[0], o[1], candidate, targets, vocabulary);
            Facts.Match cached = Facts.match(Facts.offer(o[0], o[1]), o[0], Facts.norm(candidate), targets, terms);
            assertThat(cached).as(o[0]).isEqualTo(plain);
        }
    }
}
