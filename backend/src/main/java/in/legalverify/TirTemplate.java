package in.legalverify;

import java.util.List;

/**
 * The State Bank of India Title Investigation Report: Annexure-B (39 points), Annexure C-1 (certificate of title) and the
 * Annexure to TIR (17 observations). Questions follow the bank's wording; answers are drafted per case and edited by the advocate.
 */
final class TirTemplate {
    private TirTemplate() {}

    /** section: B = Annexure-B, X = Annexure to TIR. */
    record Row(String key, String section, String no, String question) {}

    static final String TBV = "Not available in the documents produced. To be verified.";

    private static Row b(String key, String no, String q) {
        return new Row(key, "B", no, q);
    }

    private static Row x(String key, String no, String q) {
        return new Row(key, "X", no, q);
    }

    /** Filled from the case owner's details, not drafted by AI. */
    static final List<String> DETAIL_KEYS = List.of("b1a", "b1b", "b1c", "b2a", "b4");

    static final List<Row> ROWS = List.of(
            b("b1a", "1.", "(a) Name of the Branch/Business Unit/Office seeking opinion."),
            b("b1b", "", "(b) Reference No. and date of the letter under the cover of which the documents tendered for scrutiny are forwarded."),
            b("b1c", "", "(c) Name of the Borrower."),
            b("b2a", "2.", "(a) Type of Loan"),
            b("b2b", "", "(b) Type of property"),
            b("b3a", "3.", "(a) Name of the unit/concern/company/person offering the property/(ies) as security."),
            b("b3b", "", "(b) Constitution of the unit/concern/person/body/authority offering the property for creation of charge."),
            b("b3c", "", "(c) State as to under what capacity is security offered (whether as joint applicant or borrower or as guarantor, etc.)"),
            b("b4", "4.", "Value of loan (Rs. in Crores)"),
            b("b5a", "5.", "Complete or full description of the immovable property/(ies) offered as security including the following details:\n(a) Survey Number."),
            b("b5b", "", "(b) Door/House No: (in case of house property)"),
            b("b5c", "", "(c) Extent/area including plinth/built up area in case of house property."),
            b("b5d", "", "(d) Locations like name of the place, village, city, registration sub-district etc., with boundaries."),
            b("b6a", "6.", "a) Particulars of the documents scrutinized, serially and chronologically."),
            b("b6b", "", "b) Nature of documents verified and as to whether they are original or certified copies or registration extracts duly certified. (Only originals or certified extracts from the registering / land / revenue / other authorities be examined.)"),
            b("b7a", "7.", "(a) Whether certified copy of all title documents are obtained from the relevant sub-registrar office and compared with the documents made available by the proposed mortgagor?"),
            b("b7b", "", "(b) Whether all pages in the certified copies of the documents which are obtained directly from Sub Registrar's office have been verified page by page with the original documents submitted?"),
            b("b7c", "", "(c) Whether the certified copy of title documents are not available, the copy provided should be compared with the original to ascertain whether the total page numbers in the copy tally page by page with the original produced."),
            b("b8a", "8.", "(a) Whether the records of registrar office or revenue authorities relevant to the property in question are available for verification through any online portal or computer system?"),
            b("b8b", "", "(b) If such online/computer records are available, whether any verification or cross checking are made and the comments/findings in the regard."),
            b("b8c", "", "(c) Whether the genuineness of the stamp paper is possible to be got verified from any online portal and if so whether such verification was made?"),
            b("b8d", "", "(d) Whether proper registrations of documents completed. Details thereof to be provided."),
            b("b9a", "9.", "(a) Property offered as security falls within the jurisdiction of which Sub-Registrar Office?"),
            b("b9b", "", "(b) Whether it is possible to have registration of documents in respect of the property in question at more than one office of sub-registrar/district registrar/registrar-general. If so, please name all such offices?"),
            b("b9c", "", "(c) Whether search has been made at all the offices named at (b) above?"),
            b("b9d", "", "(d) Whether the searches in the offices of registering or any other records reveals registration of multiple title documents in respect of the property in question?"),
            b("b10a", "10.", "(a) Chain of title tracing the title from the oldest title deed to the latest title deed establishing title of the property in question from the predecessors in title/interest to the current title holder. (For loans of Rs. 1.00 crore and above, search of title/encumbrances for not less than 30 years is mandatory.)"),
            b("b10b", "", "(b) Whether minor's interest or other clog on title are involved, search should be made for a further period depending on the need for clearance of such clog on the title."),
            b("b10c", "", "(c) Nature of minor's interest, if any and if so, whether creation of mortgage could be possible, the modalities/procedure to be followed including court permission to be obtained and the reasons for coming to such conclusion."),
            b("b11", "11.", "Nature of Title of the intended Mortgagor over the Property (whether full ownership rights, Leasehold Rights, Occupancy/Possessory Rights or Inam Holder or Govt. Grantee/Allottee etc.)"),
            b("b11own", "", "If ownership rights: a) Details of the Conveyance Documents b) Whether the documents is properly stamped c) Whether the documents is properly registered"),
            b("b11lease", "", "If leasehold, whether: (a) Lease Deed is duly stamped and registered (b) Lessee is permitted to mortgage the Leasehold right (c) Duration of the Lease/unexpired period of lease (d) if a sub-lease, whether the lease deed permits sub-leasing and mortgage by the sub-lessee (e) whether the leasehold rights permit the creation of any superstructure (f) right to get renewal of the leasehold rights and nature thereof"),
            b("b11grant", "", "If Govt. Grant/allotment/Lease-cum-Sale Agreement/Occupancy/Inam Holder/Allottee etc., whether: (a) grant/agreement provides for alienable rights to the mortgage with or without conditions (b) the mortgagor is competent to create charge on such property (c) any permission from Govt. or any other authority is required for creation of mortgage and if so whether such valid permission is available."),
            b("b12", "12.", "Has the property been transferred by way of Gift/Settlement Deed, whether: (a) duly stamped and registered (b) attested by two witnesses (c) transfers the property to Donee (d) the Donee has accepted the gift (e) any restriction on the Donor (f) the Donee is in possession (g) any life interest is reserved (h) any other aspect affecting the validity of the title passed through the gift/settlement deed."),
            b("b13", "13.", "Has the property been transferred by way of partition/Family settlement deeds: (a) whether the original deed is available for deposit (b) whether mutation has been effected (c) whether the mortgagor is in possession and enjoyment of his share (d) whether the partition is valid in law (e) in respect of partition by a decree of court, whether such decree has become final (f) whether any of the documents are executed in counterparts or in more than one set."),
            b("b14", "14.", "Whether the title documents include any testamentary documents/wills? (a) registered or unregistered (b) mandatory probate (c) mutation on the basis of will (d) original will available (e) original death certificate of the testator available (f) circumstances establishing it is the last will (g) comments on the declaration by all beneficiaries, etc."),
            b("b15", "15.", "Whether the property is subject to any Wakf rights/belongs to church/temple or any religious/other institutions. (a) Any restriction in creation of charges on such properties? (b) Precautions/Permissions, if any, for creation of mortgage?"),
            b("b16", "16.", "(a) Whether the property is a HUF/Joint Family property (b) whether the mortgage is for family benefit/legal necessity and the major coparceners have no objection/join in execution (c) any other aspect which may adversely affect the validity of security in such cases."),
            b("b17", "17.", "(a) Whether the property belongs to any trust or is subject to the rights of any trust? (b) private or public trust, and whether the trust deed authorises the mortgage (c) additional precautions/permissions (d) requirements under the central/state laws applicable to the trust."),
            b("b18", "18.", "Is the property Agricultural land? (a) Whether the local laws permit mortgage of agricultural land and any restrictions for creation/enforcement of mortgage (b) other relevant records as per local laws (c) in case of conversion of agricultural land, whether the requisite procedure was followed/permission obtained."),
            b("b19a", "19.", "(a) Whether the property is affected by any local laws or other regulations having a bearing on the creation of security (viz. Agricultural Laws, Weaker Sections, Minorities, Land Laws, SEZ Regulations, Coastal Zone Regulations, Environmental Clearance, etc.)"),
            b("b19b", "", "(b) Additional aspects relevant for investigation of title as per local laws."),
            b("b20", "20.", "(a) Whether the property is subject to any pending or proposed land acquisition proceedings? (b) Whether any search/enquiry is made with the Land Acquisition Officer and the outcome of such search/enquiry."),
            b("b21a", "21.", "(a) Whether the property is involved in or subject matter of any litigation which is pending or concluded?"),
            b("b21b", "", "(b) If so, whether such litigation would adversely affect the creation of a valid mortgage or have any implication on its future enforcement?"),
            b("b21c", "", "(c) Whether the title documents have any court seal/marking which points out any litigation/attachment/security to court in respect of the property in question?"),
            b("b22", "22.", "In case of partnership firm: (a) whether the property belongs to the firm and the deed is registered (b) property belonging to partners thrown on hotchpot (c) whether the person(s) creating mortgage has/have authority to create mortgage on behalf of the firm."),
            b("b23", "23.", "Whether the property belongs to a Limited Company: borrowing powers, board resolution, authorisation, registration of prior charges with the Registrar of Companies, Articles of Association; if purchased from another company or LLP, the RoC search of charges and whether they have been satisfied."),
            b("b24", "24.", "In case of Societies, Associations, the required authority/power to borrow and whether the mortgage can be created, and the requisite resolutions, bye-laws."),
            b("b25", "25.", "(a) Whether any POA is involved in the chain of title? (b) whether it is coupled with interest (c) if executed by the POA holder, the type of POA (d), (e) verification of the POA (f) whether it was in force on the date of execution (g) genuineness (h) opinion on its enforceability and validity."),
            b("b26", "26.", "Whether mortgage is being created by a POA holder; genuineness of the Power of Attorney, extent of powers and whether it is properly executed/stamped/authenticated."),
            b("b27", "27.", "If the property is a flat/apartment or residential/commercial complex: promoter's/land owner's title, development agreement/POA, authority of the developer, independent title verification, agreement of sale, stamp duty, building plan approval, conveyance to society, occupancy certificate, society membership/share certificate/NOC, compliance with local laws, noting of bank charge with the society, lay-out approval for vacant land, and whether the numbering of units tallies in all documents."),
            b("b27rera", "", "II. Whether the project comes under the Real Estate (Regulation and Development) Act 2016; whether registered with the Real Estate Regulatory Authority (details); whether the registered agreement for sale is executed; whether the details are verified on the RERA website."),
            b("b28", "28.", "Encumbrances, Attachments, and/or claims whether of Government, Central or State or other Local authorities or Third-Party claims, Liens etc. and details thereof."),
            b("b29", "29.", "The period covered under the Encumbrance Certificate and the name of the person in whose favor the encumbrance is created and if so, satisfaction of charge, if any."),
            b("b30", "30.", "Details regarding property tax or land revenue or other statutory dues paid/payable as on date and if not paid, what remedy?"),
            b("b31", "31.", "(a) Urban land ceiling clearance, whether required and if so, details thereon (b) Whether No Objection Certificate under the Income Tax Act is required/obtained."),
            b("b32", "32.", "(a) Details of RTC extracts/mutation extracts/Khata extract pertaining to the property in question (b) Whether the name of the mortgagor is reflected as owner in the revenue/Municipal/village records?"),
            b("b33", "33.", "(a) Whether the property offered as security is clearly demarcated? (b) Whether the demarcation/partition of the property is legally valid? (c) Whether the property has clear access as per documents?"),
            b("b34", "34.", "(a) Whether the property can be identified from documents relating to electricity connection, water connection, Sales Tax Registration, other utility bills (b) Discrepancy/doubtful circumstances, if any, revealed on such scrutiny?"),
            b("b35", "35.", "Whether the documents i.e. Valuation report/approved sanctioned plan reflect/indicate any difference/discrepancy in the boundaries in relation to the Title document/other documents."),
            b("b36", "36.", "(a) Whether the bank will be able to enforce the SARFAESI Act if required against the property offered as security? (b) Property is SARFAESI compliant (Y/N)"),
            b("b37", "37.", "(a) Whether original title deeds are available for creation of equitable mortgage (b) In case of absence of original title deeds, details of legal and other requirements for creation of a proper, valid and enforceable mortgage by deposit of certified extracts duly certified, and any precaution to be taken by the bank."),
            b("b38", "38.", "Additional suggestions, if any, to safeguard the interest of bank/ensuring the perfection of security."),
            b("b39", "39.", "The specific persons who are required to create mortgage to deposit documents creating mortgage."),
            x("x01", "01", "Who is competent to execute the sale deed in favor of the buyer i.e. the prospective borrower/s: owner of the Flat / land owner / developer-builder or both"),
            x("x02", "02", "Competence of vendors is established by (Ex. Conveyance Deed/Development Agreement/POA/Gift Deed/Successions)"),
            x("x03", "03", "The property mentioned in S.No.07 of TIR falls to the share of, as per Development Agreement: Developer/Builder (or) the Land Owner (or) Both"),
            x("x04", "04", "The capacity in which the vendors are to subscribe their signature to the proposed sale deed (Owner/POA holder/Managing Partner/Managing Director)"),
            x("x05", "05", "Sale Agreement: the details of vendors and vendees and their capacities are correctly spelt out and properly signed."),
            x("x06", "06", "Draft Sale Deed: the details of vendors and vendees and their capacities are correctly spelt out and properly signed."),
            x("x07", "07", "Sale consideration is payable to (as per sale agreement)"),
            x("x08", "08", "Validity period of the approved plan"),
            x("x09", "09", "Sale agreement is valid up to"),
            x("x10", "10", "Flow of title involves Gift Deed, hence reference to Law Officer is required."),
            x("x11", "11", "Whether the development agreement is registered?"),
            x("x12", "12", "If unregistered, whether the construction is complete?"),
            x("x13", "13", "Whether vetting is required?"),
            x("x14", "14", "Originals/certified copies of link documents are verified covering a period of"),
            x("x15", "15", "Flow chart is prepared covering all transactions up till and including the present sale agreement, including intermittent gifts/wills/partitions as covered in the tracing of title"),
            x("x16", "16", "Confirm that papers relating to 1. Electricity connection 2. Water connection 3. Sales Tax registration (any two) are verified to facilitate identification of the property being offered as security"));

    /** Free-text parts of the report that are not question rows. */
    static final List<String> TEXT_KEYS = List.of("flow_of_title", "schedule", "c1_status", "c1_ec_period", "c1_encumbrances",
            "c1_minor", "c1_owner", "c1_reasons");

    static boolean known(String key) {
        return ROWS.stream().anyMatch(r -> r.key().equals(key)) || TEXT_KEYS.contains(key);
    }

    /** Annexure C-1 in the bank's words; the blanks are filled from the report. Shown only when title is certified. */
    static List<String> certificate(String borrower, String owner, String ecPeriod, String encumbrances, String minor) {
        return List.of(
                "1. I have examined the documents of the applicant intended to be deposited relating to the schedule property/(ies) offered as security by way of Equitable Mortgage, and the documents of title referred to in the Opinion are valid evidence of right, title and interest; if the said Equitable Mortgage is created, it will satisfy the requirements of creation of Equitable Mortgage, and I further certify that:",
                "2. I have examined the Documents in detail, taking into account all the Guidelines in the check list vide Annexure B and the other relevant factors.",
                "3. I confirm having made a search in the Land/Revenue records. I also confirm having verified and checked the records of the relevant Government Offices, Sub-Registrar(s) Office(s), Revenue Records, Municipal/Panchayat Office, Land Acquisition Office, Registrar of Companies Office and Wakf Board (wherever applicable). I do not find anything adverse which would prevent the Title Holders from creating a valid Mortgage. I am liable/responsible if any loss is caused to the Bank due to negligence on my part or by my agent in making the search.",
                "4. Following scrutiny of Land Records/Revenue Records, relative Title Deeds, certified copies of such title deeds obtained from the concerned registrar office and the encumbrance certificate (EC), I hereby certify the genuineness of the Title Deeds. Suspicion/doubt, if any, has been clarified by making necessary enquiries.",
                "5. There are no prior Mortgage/Charges/encumbrances whatsoever, as could be seen from the Encumbrance Certificate for the period " + ecPeriod
                        + " pertaining to the Immovable Property/ties covered by the above said Title Deeds" + (encumbrances.isBlank() ? "." : ", except: " + encumbrances),
                "6. In case of second/subsequent charge in favour of the Bank, there are no other mortgages/charges other than already stated in the Loan documents and agreed to by the Mortgagor and the Bank.",
                "7. Minor/(s) and his/their interest in the property/(ies) is to the extent of: " + minor + ".",
                "8. The Mortgage, if created, will be available to the Bank for the liability of the Borrower(s), " + borrower + ".",
                "9. I certify that " + owner + " is/are having clear and absolute marketable title over the Schedule property/(ies). I further certify that the above title deeds are genuine and a valid mortgage can be created and the said Mortgage would be enforceable.",
                "10. In case of creation of Mortgage by Deposit of title deeds, I certify that the deposit of the title deeds/documents listed in the List of Documents Scrutinized would create a valid and enforceable mortgage. There are no legal impediments for creation of the Mortgage under any applicable Law/Rules in force.",
                "11. It is certified that the property is SARFAESI compliant.");
    }
}
