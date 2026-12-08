package com.muri.carlog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VpicTest {
    @Test
    fun parsesDecodedVin() {
        val json = """{"Count":1,"Message":"Results returned successfully","Results":[{
            "Make":"VOLKSWAGEN","Model":"Golf","ModelYear":"2019","Trim":"SE","Series":"","BodyClass":"Hatchback/Liftback/Notchback",
            "DisplacementCC":"1984.0","DisplacementL":"1.984","EngineConfiguration":"In-Line","EngineCylinders":"4",
            "EngineKW":"","EngineHP":"147","EngineModel":"CZPB","FuelTypePrimary":"Gasoline",
            "TransmissionStyle":"Automatic","TransmissionSpeeds":"7","PlantCountry":"GERMANY","ErrorCode":"0"}]}"""
        val r = VpicClient.parse(json)
        val info = r.info!!
        assertEquals("Volkswagen", info.make)
        assertEquals(2019, info.year)
        assertEquals(1984, info.displacementCcm)
        assertEquals(109, info.powerKw)
        assertEquals("bencin", info.fuel)
        assertEquals("2.0 In-Line 4 109 kW", info.engine)
        assertEquals("Najdeno v spletni bazi NHTSA.", r.message)
    }

    @Test
    fun unknownVinGivesMessage() {
        val json = """{"Results":[{"Make":"","Model":"","ModelYear":"","ErrorCode":"7","ErrorText":"Manufacturer is not registered"}]}"""
        val r = VpicClient.parse(json)
        assertNull(r.info)
    }

    @Test
    fun keepsShortAcronyms() {
        val r = VpicClient.parse("""{"Results":[{"Make":"BMW","Model":"X3","ModelYear":"2020"}]}""")
        assertEquals("BMW", r.info!!.make)
    }
}
