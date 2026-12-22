package keel;

/** A cut-down ISO 20022 pacs.008 credit transfer. It carries the main fields, not the full schema. */
final class Iso20022 {
    static String pacs008(Payment p) {
        return """
                <Document xmlns="urn:iso:std:iso:20022:tech:xsd:pacs.008.001.08">
                  <FIToFICstmrCdtTrf>
                    <GrpHdr><MsgId>%1$s</MsgId><CreDtTm>%2$s</CreDtTm><NbOfTxs>1</NbOfTxs></GrpHdr>
                    <CdtTrfTxInf>
                      <PmtId><EndToEndId>%1$s</EndToEndId></PmtId>
                      <IntrBkSttlmAmt Ccy="INR">%3$d.%4$02d</IntrBkSttlmAmt>
                      <Cdtr><Nm>%5$s</Nm></Cdtr>
                    </CdtTrfTxInf>
                  </FIToFICstmrCdtTrf>
                </Document>
                """.formatted(p.id().toString().replace("-", ""), p.createdAt(), p.amount() / 100, p.amount() % 100,
                escape(p.beneficiary()));
    }

    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private Iso20022() {}
}
