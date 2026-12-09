package com.muri.carlog.core

import java.net.URLEncoder

/** A web page to open in the browser, with what it is for. */
data class WebLink(val group: String, val title: String, val url: String)

/**
 * Free sources that have no open API (forums, EU/German recall databases, TÜV/ADAC reliability
 * reports): the app opens a ready-made search in the browser instead of copying their content.
 */
object SafetyLinks {
    fun forVehicle(v: Vehicle): List<WebLink> {
        val make = v.make.substringBefore(" (").trim()
        val model = v.model.trim()
        val name = listOf(make, model).filter { it.isNotBlank() }.joinToString(" ")
        if (name.isBlank()) return emptyList()
        val year = (v.year ?: v.firstRegistration?.year)?.toString().orEmpty()
        val engine = v.engineCode.ifBlank { v.engine }.trim()
        val withEngine = listOf("\"$name\"", engine).filter { it.isNotBlank() }.joinToString(" ")

        val recalls = "Odpoklici in tovarniške napake"
        val issues = "Znane težave na forumih"
        val reliability = "Zanesljivost (statistike)"
        return buildList {
            add(WebLink(recalls, "Proizvajalec: preverjanje odpoklica po VIN", google("$make recall check VIN odpoklic")))
            add(WebLink(recalls, "EU Safety Gate (odpoklici v EU)", google("site:ec.europa.eu safety-gate $name")))
            add(WebLink(recalls, "KBA Rückrufe (Nemčija)", google("KBA Rückruf $name $year")))
            add(WebLink(issues, "Slovenski forumi", google("$withEngine težave okvara km forum")))
            add(WebLink(issues, "Nemški forumi (motor-talk)", google("site:motor-talk.de $withEngine Probleme km")))
            add(WebLink(issues, "Reddit", google("site:reddit.com $withEngine problems miles")))
            if (make.isNotBlank() && model.isNotBlank()) {
                add(
                    WebLink(
                        issues, "CarComplaints (ZDA)",
                        "https://www.carcomplaints.com/${path(make)}/${path(model.substringBefore(' '))}/" + (if (year.isNotBlank()) "$year/" else ""),
                    ),
                )
            }
            add(WebLink(reliability, "TÜV Report (napake na tehničnem pregledu)", google("TÜV Report $name Mängel")))
            add(WebLink(reliability, "ADAC statistika okvar", google("ADAC Pannenstatistik $name")))
        }
    }

    private fun google(q: String) = "https://www.google.com/search?q=" + URLEncoder.encode(q.trim(), "UTF-8")

    private fun path(s: String) = URLEncoder.encode(s.replace(' ', '_'), "UTF-8")
}
