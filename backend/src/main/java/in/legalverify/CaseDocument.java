package in.legalverify;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "case_documents", uniqueConstraints = @UniqueConstraint(columnNames = {"caseId", "sha256"}))
public class CaseDocument {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    public UUID caseId;
    public String fileName;
    public String tag;
    public String sha256;
    @Column(columnDefinition = "text")
    public String factsJson;
    /** [{page, line, text}] from the OCR service: every line, PII-masked. Null for files uploaded before the reader. */
    @Column(columnDefinition = "text")
    public String linesJson;
    /** Line-by-line reading (see DocumentReaderService): progress while running, the full result when done. */
    @Column(columnDefinition = "text")
    public String readingJson;
}
