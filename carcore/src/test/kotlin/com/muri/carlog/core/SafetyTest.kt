package com.muri.carlog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SafetyTest {
    private val today = LocalDate.of(2026, 12, 9)

    @Test
    fun parsesRecallsInEitherKeyCase() {
        val pascal = """
            {"Count":2,"Message":"Results returned successfully","results":[
              {"Manufacturer":"Volkswagen Group of America","NHTSACampaignNumber":"15V123000","parkIt":false,
               "ReportReceivedDate":"18/02/2015","Component":"AIR BAGS:FRONTAL:DRIVER SIDE:INFLATOR MODULE",
               "Summary":"The driver air bag may not deploy.","Consequence":"Increased risk of injury.",
               "Remedy":"Dealers will replace the clockspring, free of charge.","ModelYear":"2015","Make":"VOLKSWAGEN","Model":"GOLF"},
              {"NHTSACampaignNumber":"16V001000","ReportReceivedDate":"05/01/2016","Component":"FUEL SYSTEM, DIESEL","Summary":"Fuel leak."}
            ]}
        """.trimIndent()
        val recalls = NhtsaSafety.parseRecalls(pascal)
        assertEquals(2, recalls.size)
        assertEquals("16V001000", recalls[0].id) // newest first
        assertEquals(LocalDate.of(2015, 2, 18), recalls[1].date)
        assertEquals("https://www.nhtsa.gov/recalls?nhtsaId=15V123000", recalls[1].url)
        assertTrue(recalls[1].remedy.contains("clockspring"))

        val camel = """{"count":1,"results":[{"nhtsaCampaignNumber":"23V085000","reportReceivedDate":"2023-02-15T00:00:00.000Z","component":"STEERING","summary":"x"}]}"""
        val r = NhtsaSafety.parseRecalls(camel).single()
        assertEquals("23V085000", r.id)
        assertEquals(LocalDate.of(2023, 2, 15), r.date)
        assertEquals(0, NhtsaSafety.parseRecalls("{}").size)
        assertEquals(0, NhtsaSafety.parseRecalls("not json").size)
    }

    @Test
    fun readsMileageFromOwnerText() {
        assertEquals(72_000, NhtsaSafety.mileageKm("THE APPROXIMATE FAILURE MILEAGE WAS 45,000."))
        assertEquals(100_000, NhtsaSafety.mileageKm("AT 62000 MILES THE TIMING CHAIN FAILED"))
        assertEquals(129_000, NhtsaSafety.mileageKm("WATER PUMP LEAKING AT 80K MILES"))
        assertNull("short trips are not the odometer", NhtsaSafety.mileageKm("I DROVE 5 MILES AND IT STALLED AT 40 MPH"))
        // The odometer is the largest reading in the text.
        assertEquals(97_000, NhtsaSafety.mileageKm("DRIVING 800 MILES AWAY, CAR HAS 60,100 MILES"))
    }

    @Test
    fun groupsComplaintsIntoFaultsWithKmRange() {
        fun c(id: String, text: String, comp: String = "ENGINE", crash: Boolean = false) =
            Complaint(id, null, listOf(comp), text, crash, false, NhtsaSafety.mileageKm(text))
        val list = listOf(
            c("1", "WATER PUMP FAILED AT 50,000 MILES, COOLANT EVERYWHERE"),
            c("2", "THE WATER PUMP LEAKED. MILEAGE WAS 60,000"),
            c("3", "WATER PUMP AND THERMOSTAT HOUSING REPLACED AT 70000 MILES"),
            c("4", "DSG MECHATRONIC FAILURE AT 90,000 MILES", "POWER TRAIN", crash = true),
            c("5", "DSG JERKS WHEN STARTING", "POWER TRAIN"),
            c("6", "SCREEN WENT BLACK", "ELECTRICAL SYSTEM"),
        )
        val issues = NhtsaSafety.summarize(list)
        val pump = issues.first { it.title.startsWith("Vodna črpalka") }
        assertEquals(3, pump.reports)
        assertEquals(97_000, pump.kmFrom)
        assertEquals(113_000, pump.kmTo)
        val dsg = issues.first { it.title.startsWith("Menjalnik DSG") }
        assertEquals("visoka", dsg.severity)
        assertNull("only one km reading: no range", dsg.kmFrom)
        // "SCREEN" must not count as "SCR" (AdBlue).
        assertTrue(issues.none { it.title.startsWith("AdBlue") })
    }

    @Test
    fun parsesComplaintsWithArrayOrStringComponents() {
        val json = """
            {"count":2,"message":"Results returned successfully","results":[
              {"odiNumber":11234567,"manufacturer":"Volkswagen","crash":false,"fire":true,"numberOfInjuries":0,
               "dateOfIncident":"04/15/2019","dateComplaintFiled":"04/20/2019","vin":"3VWD17AJ",
               "components":"ENGINE,ELECTRICAL SYSTEM","summary":"CAR CAUGHT FIRE AT 85,000 MILES"},
              {"odiNumber":"11234568","crash":"Y","components":["POWER TRAIN"],"summary":"TRANSMISSION","dateOfIncident":"20190105"}
            ]}
        """.trimIndent()
        val list = NhtsaSafety.parseComplaints(json)
        assertEquals(2, list.size)
        assertEquals(listOf("ENGINE", "ELECTRICAL SYSTEM"), list[0].components)
        assertEquals(LocalDate.of(2019, 4, 15), list[0].date)
        assertTrue(list[0].fire)
        assertEquals(137_000, list[0].km)
        assertTrue(list[1].crash)
        assertEquals(LocalDate.of(2019, 1, 5), list[1].date)
        assertEquals("Pogon in menjalnik", NhtsaSafety.componentName("POWER TRAIN:AUTOMATIC TRANSMISSION"))
        assertEquals(listOf("Golf Variant", "Golf", "Golf-Variant"), NhtsaSafety.modelCandidates(" Golf  Variant"))
        assertEquals("Mercedes-Benz", NhtsaSafety.usMake("Mercedes"))
    }

    @Test
    fun decodesModelFromVin() {
        val golf = VinDecoder.decode("WVWZZZAUZFW000001", today)
        assertEquals("Golf", golf.model)
        assertEquals("Golf VII (AU)", golf.generation)
        assertTrue(golf.summary().contains("Golf VII"))
        assertEquals("Octavia", VinDecoder.decode("TMBZZZ5EZF0000001", today).model)
        val merc = VinDecoder.decode("WDD2040081A000001", today)
        assertEquals("C-razred", merc.model)
        assertEquals("C-razred (204)", merc.generation)
        assertNull(VinDecoder.decode("VF1RFB00X51234567", today).model)
    }

    @Test
    fun remindsAboutRecallsAndFaultsNearCurrentKm() {
        val issue = KnownIssue("Veriga razvoda", "Motor", kmFrom = 100_000, kmTo = 140_000, reports = 12, severity = "visoka", source = "NHTSA")
        val far = KnownIssue("Turbina", "Motor", kmFrom = 200_000, kmTo = 250_000, source = "NHTSA")
        val noKm = KnownIssue("Infozabavni sistem", "Elektrika", source = "NHTSA")
        val insights = VehicleInsights(today, recalls = listOf(Recall("15V123000", component = "AIR BAGS:FRONTAL")), issues = listOf(issue, far, noKm))
        val r = ReminderEngine.insightReminders(insights, 95_000)
        assertEquals(2, r.size)
        assertTrue(r[0].title.startsWith("Odpoklici: 1"))
        assertTrue(r[1].title.contains("Veriga razvoda"))
        val dismissed = ReminderEngine.insightReminders(insights.copy(dismissed = setOf(issue.key, r[0].key)), 95_000)
        assertTrue(dismissed.isEmpty())

        val v = Vehicle(make = "VW", model = "Golf", currentKm = 120_000, currentKmDate = today, insights = insights)
        val all = ReminderEngine.reminders(v, emptyList(), today)
        assertTrue(all.any { it.key == issue.key })
        // Survives a save/load round trip.
        val back = AppData.decode(AppData(vehicles = listOf(v)).encode()).vehicles.single()
        assertEquals(insights, back.insights)
    }

    @Test
    fun parsesAiIssueResearch() {
        val reply = """
            Here you go:
            {"summary":"Zanesljiv model.","issues":[{"title":"Raztezanje verige","component":"Motor","km_from":"90.000","km_to":150000,
              "severity":"Visoka","description":"Ropot ob zagonu","fix":"Komplet verige, 900 €","sources":[{"title":"motor-talk","url":"https://www.motor-talk.de/x"},{"title":"bad","url":"ftp://x"}]}],
             "recalls":[{"id":"24AX","date":"2024-03-01","component":"Zavore","summary":"Cev","remedy":"Menjava","source":"KBA","url":"https://kba.de/x"}]}
        """.trimIndent()
        val r = CarAi.parseIssues(reply, "Claude")
        assertEquals("Zanesljiv model.", r.summary)
        val i = r.issues.single()
        assertEquals(90_000, i.kmFrom)
        assertEquals("visoka", i.severity)
        assertEquals(1, i.links.size)
        assertEquals("Claude", i.source)
        val rc = r.recalls.single()
        assertEquals(LocalDate.of(2024, 3, 1), rc.date)
        assertEquals("KBA · Claude", rc.source)
        assertNotNull(CarAi.parseIssues("brez JSON", "Claude").rawText)
    }

    @Test
    fun buildsBrowserSearches() {
        val links = SafetyLinks.forVehicle(Vehicle(make = "Volkswagen", model = "Golf Variant", year = 2015, engineCode = "CRKB"))
        assertTrue(links.any { it.url == "https://www.carcomplaints.com/Volkswagen/Golf/2015/" })
        assertTrue(links.all { it.url.startsWith("https://") })
        assertTrue(links.first { it.title.startsWith("Nemški") }.url.contains("CRKB"))
        assertTrue(SafetyLinks.forVehicle(Vehicle()).isEmpty())
    }
}
