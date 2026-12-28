package in.legalverify;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** A verification case. The random UUID is the access token: there are no user accounts in the MVP. */
@Entity
@Table(name = "cases")
public class CaseRecord {
    @Id
    public UUID id = UUID.randomUUID();
    public Instant createdAt = Instant.now();
    public boolean paid;
    public String orderId;
    @Column(columnDefinition = "text")
    public String analysisJson;

    // The advocate named on the opinion. Their name appears on it only once they approve through their review link.
    public String advocateName;
    public String advocateEnrolment;
    @Column(columnDefinition = "text")
    public String advocateAddress;
    @Column(unique = true)
    public String reviewToken;
    public Instant approvedAt;
    /** The opinion exactly as the advocate approved it: {opinion:[{heading,body}], requisitions:[], declaration}. */
    @Column(columnDefinition = "text")
    public String approvedJson;

    /** Pending-documents checklist marks set by the owner: {key: {status, note}}. See PendingDocuments. */
    @Column(columnDefinition = "text")
    public String checklistJson;

    /** Upload-only link for the seller or owner: shows the pending documents and accepts files, nothing else. */
    @Column(unique = true)
    public String shareToken;

    /** SBI Title Investigation Report: drafted answers and the owner's and advocate's edits. See TirService. */
    @Column(columnDefinition = "text")
    public String tirJson;

    /** New documents or a new advocate mean the approved opinion no longer covers this case. */
    public void clearApproval() {
        approvedAt = null;
        approvedJson = null;
    }

    public boolean approved() {
        return approvedAt != null && approvedJson != null;
    }
}
