package in.legalverify;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface CaseRepository extends JpaRepository<CaseRecord, UUID> {
    java.util.Optional<CaseRecord> findByReviewToken(String reviewToken);

    java.util.Optional<CaseRecord> findByShareToken(String shareToken);
}
