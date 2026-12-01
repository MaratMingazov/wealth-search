package com.wealthsearch.quality

import com.wealthsearch.domain.NewClient
import com.wealthsearch.domain.NewDocument
import com.wealthsearch.service.ClientService
import com.wealthsearch.service.DocumentService
import org.springframework.jdbc.core.simple.JdbcClient
import java.util.UUID

/**
 * Documents an advisor keeps for KYC and financial planning, and queries with the documents they should find.
 *
 * Every query is semantic: the relevant documents do not share its words (`address proof` → an electricity bill).
 * Distractors are financial documents on neighbouring topics, so the measured scores of irrelevant documents are
 * realistic, not those of random text. Some are deliberately close (a home insurance schedule names an address but
 * is not a proof of address).
 */
object QualityDataset {

	class Doc(val key: String, val client: String, val title: String, val content: String)

	/** [relevant] are [Doc.key]s; an empty set means the query is off-topic and should find nothing. */
	class Query(val text: String, val relevant: Set<String>)

	val clients = mapOf(
		"doe" to NewClient("John", "Doe", "john.doe@neviswealth.com", "Retired surgeon, prefers low-risk portfolios", emptyList()),
		"garcia" to NewClient("Maria", "Garcia", "maria.garcia@example.com", "Software engineer, saving for retirement", emptyList()),
		"li" to NewClient("Wei", "Li", "wei.li@example.com", "Inherited a family estate in 2025", emptyList()),
	)

	val documents = listOf(
		Doc(
			"electricity_bill", "doe", "Electricity bill",
			"""
			Northern Power Ltd. Utility bill for the period 1 September to 30 September 2026.
			Account holder: John Doe. Supply address: 12 High Street, London, SW1A 1AA.
			Account number: 4402 9981 37. Meter readings: previous 18 402, current 18 731; 329 kWh used.
			Energy charge £98.70, standing charge £14.20, VAT 5% £5.65. Total due £118.55,
			to be collected by direct debit on 15 October 2026.
			""".trimIndent(),
		),
		Doc(
			"bank_statement", "garcia", "Current account statement",
			"""
			Harbour Bank plc. Statement for October 2026. Ms Maria Garcia, 48 Canal Road, Manchester, M1 4BT.
			Sort code 20-45-77, account 61839920.
			01 Oct  Opening balance                           £2,140.32
			02 Oct  Card payment  Tesco Stores                   £58.48
			05 Oct  Direct debit  Council tax                   £142.00
			09 Oct  Card payment  Trainline                      £36.90
			15 Oct  Standing order  Rent, Canal Road Lettings  £1,150.00
			28 Oct  Bank credit  Payroll                       £3,412.75
			31 Oct  Closing balance                           £4,165.69
			""".trimIndent(),
		),
		Doc(
			"passport", "doe", "Passport",
			"""
			United Kingdom of Great Britain and Northern Ireland. Passport, type P, number 533918274.
			Surname: Doe. Given names: John. Nationality: British citizen. Date of birth: 14 March 1958.
			Sex: M. Place of birth: Leeds. Date of issue: 2 May 2022. Date of expiry: 2 May 2032.
			Authority: HMPO. Holder's signature on file. Certified copy made by the adviser on 3 June 2026.
			""".trimIndent(),
		),
		Doc(
			"driving_licence", "garcia", "Driving licence",
			"""
			Photocard driving licence. 1. GARCIA 2. MARIA ELENA 3. 22.07.1989 SPAIN 4a. 11.01.2021
			4b. 10.01.2031 4c. DVLA 5. GARCI857229ME9AB 8. 48 Canal Road, Manchester, M1 4BT.
			9. Categories AM/A/B/BE/B1/F/K/Q. Copy of both sides taken for the client file.
			""".trimIndent(),
		),
		Doc(
			"payslip", "garcia", "Payslip October 2026",
			"""
			Brightline Software Ltd. Employee: Maria Garcia, employee number 00871, tax code 1257L, NI QQ 12 34 56 C.
			Pay date 28 October 2026. Basic pay £5,000.00. Gross pay £5,000.00.
			Deductions: PAYE £797.25, National Insurance £325.00, pension 5% £250.00, cycle scheme £15.00.
			Net pay £3,412.75. Year to date: gross £35,000.00, PAYE £5,580.75.
			""".trimIndent(),
		),
		Doc(
			"employment_contract", "garcia", "Employment contract",
			"""
			This agreement is made between Brightline Software Ltd ("the Company") and Maria Garcia ("the Employee").

			1. Commencement. The employment begins on 1 February 2024. No period of previous employment counts
			towards continuous employment.

			2. Job title and duties. The Employee is employed as Senior Software Engineer and shall perform the
			duties reasonably assigned by the Company, including design, implementation and review of software.

			3. Place of work. The Employee's normal place of work is the Company's Manchester office. The Employee
			may work from home up to three days a week by agreement with their line manager.

			4. Hours of work. Normal working hours are 37.5 per week, Monday to Friday. The Employee may be required
			to work additional hours when necessary for the proper performance of their duties.

			5. Remuneration. The Employee's annual salary is £60,000, payable monthly in arrears on or about the 28th
			of each month by credit transfer. Salary is reviewed annually in April. The Employee is eligible for a
			discretionary annual bonus of up to 10% of salary, subject to company and individual performance.

			6. Pension. The Company operates a workplace pension scheme. The Company contributes 5% of salary and the
			Employee contributes 5% by salary deduction unless they choose to opt out.

			7. Holidays. The holiday year runs from January to December. The Employee is entitled to 25 working
			days of paid holiday in addition to public holidays.

			8. Sickness. The Employee shall notify their line manager of absence by 10 am on the first day.
			Statutory sick pay is paid in accordance with the regulations in force at the time.

			9. Termination. After the probationary period, either party may terminate the employment by giving
			three months' written notice. The Company may pay salary in lieu of notice.

			10. Confidentiality. The Employee shall not, during or after the employment, disclose any confidential
			information of the Company, its clients or suppliers.
			""".trimIndent(),
		),
		Doc(
			"tax_return", "doe", "Self assessment tax return 2025-26",
			"""
			HM Revenue & Customs. SA100 for the year ended 5 April 2026. Taxpayer: John Doe, UTR 81726 35491.
			Pensions received £38,400. Interest from UK banks £2,310. Dividends from UK companies £6,850.
			Property income: none. Total income £47,560. Personal allowance £12,570.
			Income tax due £7,602.40. Paid on account £7,100.00. Balancing payment £502.40, due 31 January 2027.
			Filed online on 14 November 2026, submission receipt 3F7A-221C.
			""".trimIndent(),
		),
		Doc(
			"pension_statement", "doe", "Pension plan annual statement",
			"""
			Meridian Life. Personal pension plan PP-7713920, annual statement as at 30 June 2026. Member: John Doe.
			Fund value at 1 July 2025 £412,880; contributions £0; investment growth £21,940; charges £2,105;
			drawdown payments £38,400. Fund value at 30 June 2026 £394,315.
			Investment choice: Meridian Cautious Managed. Selected retirement age 65; flexi-access drawdown since 2023.
			""".trimIndent(),
		),
		Doc(
			"401k_statement", "li", "401(k) account summary",
			"""
			Fidelity Investments. 401(k) plan of Atlas Robotics Inc. Participant: Wei Li.
			Quarter ending September 30, 2026. Beginning balance ${'$'}184,220.17. Employee deferrals ${'$'}5,750.00,
			employer match ${'$'}2,875.00, gains ${'$'}6,412.33. Ending balance ${'$'}199,257.50. Vested balance 100%.
			Allocation: Target Date 2055 Fund 80%, US Large Cap Index 20%.
			""".trimIndent(),
		),
		Doc(
			"probate", "li", "Grant of probate",
			"""
			In the High Court of Justice, the Principal Registry of the Family Division. Grant of representation.
			Estate of Li Chen, deceased, late of 7 Orchard Lane, Cambridge, who died on 3 March 2025.
			Probate is granted to Wei Li, son and executor named in the will. Gross value of estate £1,240,000,
			net value £1,185,500. The executor is to administer the estate according to law and distribute it
			to the beneficiaries.
			""".trimIndent(),
		),
		Doc(
			"property_sale", "li", "Completion statement, 7 Orchard Lane",
			"""
			Hartley & Moss Solicitors. Completion statement. Seller: Wei Li, executor of the estate of Li Chen.
			Property: 7 Orchard Lane, Cambridge, CB2 8PQ. Completion date 16 January 2026.
			Sale price £865,000. Less estate agent's fee £10,380, legal fees £2,400, redemption of mortgage £0.
			Balance due to the seller £852,220, transferred to Harbour Bank account ending 4471.
			""".trimIndent(),
		),
		// Distractors: neighbouring financial topics, relevant to none of the queries.
		Doc(
			"risk_questionnaire", "garcia", "Investment risk profile questionnaire",
			"""
			Attitude to risk questionnaire completed by Maria Garcia on 12 March 2026.
			Investment horizon: more than 15 years. Reaction to a 20% fall in portfolio value: would hold.
			Experience: stocks and shares ISA since 2019. Capacity for loss: high.
			Resulting risk profile: 6 of 7, adventurous. Recommended asset allocation: 85% equities, 15% bonds.
			""".trimIndent(),
		),
		Doc(
			"home_insurance", "doe", "Home insurance policy schedule",
			"""
			Castle Insurance. Policy HC-2290184. Policyholder: John Doe. Insured property: 12 High Street, London.
			Period of cover 1 April 2026 to 31 March 2027. Buildings sum insured £650,000, contents £85,000.
			Accidental damage included. Excess £250. Annual premium £712.40, paid in 12 monthly instalments.
			""".trimIndent(),
		),
		Doc(
			"meeting_notes", "doe", "Review meeting notes",
			"""
			Annual review with John Doe, 3 June 2026. John wants to help his granddaughter with university costs
			from 2029, around £9,000 a year. Discussed gifting from surplus income and a junior ISA. He remains
			comfortable with the cautious portfolio. Actions: model the cash flow, send a gifting illustration.
			""".trimIndent(),
		),
	)

	val queries = listOf(
		Query("address proof", setOf("electricity_bill", "bank_statement", "driving_licence")),
		Query("ID document", setOf("passport", "driving_licence")),
		Query("income", setOf("payslip", "employment_contract")),
		Query("tax", setOf("tax_return")),
		Query("retirement savings", setOf("pension_statement", "401k_statement")),
		Query("source of wealth", setOf("probate", "property_sale")),
		// Off-topic: nothing in the advisor's files is about these.
		Query("pizza recipe", emptySet()),
		Query("football match results", emptySet()),
	)

	/**
	 * Empties the test database. The quality classes share one Spring context and database, and each loads the
	 * dataset itself (the same client emails), so each starts from scratch.
	 */
	fun reset(jdbc: JdbcClient) {
		jdbc.sql("DELETE FROM document").update() // chunks go with their documents (ON DELETE CASCADE)
		jdbc.sql("DELETE FROM client").update()
	}

	/** Stores the clients; returns their ids by key. */
	fun loadClients(clientService: ClientService): Map<String, UUID> =
		clients.mapValues { (_, client) -> clientService.create(client).id }

	/** Stores the clients and documents through the services, as the API does; returns document ids by [Doc.key]. */
	fun load(clientService: ClientService, documentService: DocumentService): Map<String, UUID> {
		val clientIds = loadClients(clientService)
		return documents.associate { doc ->
			doc.key to documentService.create(clientIds.getValue(doc.client), NewDocument(doc.title, doc.content)).id
		}
	}
}
