package com.deepidv.classifier

import com.deepidv.InternalDeepIDVApi

/**
 * The names the capture screen shows for a document the classifier recognised:
 * "Ontario Driver's License", "UK Driving Licence", "Texas Driver's License".
 * US spelling throughout, except a document's own official name, as printed
 * on it ("UK Driving Licence", "Canadian Firearms Licence").
 *
 * Built from the class id (`<country>_<region>_<kind>`), so a class added to the
 * model later still gets a sensible name from its region and kind. Every string
 * here is an English key that doubles as a string-resource key.
 */
@InternalDeepIDVApi
object DocumentClassLabels {
    /** A class's name in parts, so the screen can put it into any language. */
    sealed interface Name {
        /** A name of its own: "UK Driving Licence". */
        data class Special(val label: String) : Name

        /** A region and a kind: "Ontario" and a driver's license. */
        data class Regional(val region: String, val kind: DocumentClassKind) : Name

        /** Only the kind. */
        data class Kind(val kind: DocumentClassKind) : Name
    }

    /**
     * The display name of a class, in English, or `null` for an id with no known
     * kind. English and debugging only: applicant-facing text is built from
     * [name] and the string resources.
     */
    fun label(id: String): String? = when (val name = name(id)) {
        null -> null
        is Name.Special -> name.label
        is Name.Regional -> "${name.region} ${kindLabel(name.kind)}"
        is Name.Kind -> kindLabel(name.kind)
    }

    /** The parts of a class's name, or `null` for an id with no known kind. */
    fun name(id: String): Name? {
        specialLabels[id]?.let { return Name.Special(it) }
        val kind = DocumentClassCatalog.kind(id) ?: return null
        val parts = id.split("_")
        val region = if (parts.size >= 2) regionName(parts[0], parts[1]) else null
        return if (region == null) Name.Kind(kind) else Name.Regional(region, kind)
    }

    /** The kind as a title: "Driver's License". */
    fun kindLabel(kind: DocumentClassKind): String = when (kind) {
        DocumentClassKind.DRIVERS_LICENCE -> "Driver's License"
        DocumentClassKind.ID_CARD -> "ID Card"
        DocumentClassKind.HEALTH_CARD -> "Health Card"
        DocumentClassKind.FEDERAL -> "Government ID"
        DocumentClassKind.PASSPORT -> "Passport"
    }

    /** The region a class id's first two parts name, or `null` if it names none. */
    private fun regionName(country: String, code: String): String? = when (country) {
        "ca" -> canadianRegions[code]
        "us" -> usRegions[code]
        "gb" -> "UK"
        // A national document (`br_id`, `ar_dl`): the country is the region.
        else -> if (code == "id" || code == "dl") countryNames[country] else null
    }

    private val countryNames: Map<String, String> = mapOf(
        "ar" to "Argentina", "bo" to "Bolivia", "br" to "Brazil", "cl" to "Chile", "co" to "Colombia",
        "cr" to "Costa Rica", "cu" to "Cuba", "do" to "Dominican Republic", "ec" to "Ecuador",
        "gt" to "Guatemala", "hn" to "Honduras", "pa" to "Panama", "pe" to "Peru", "py" to "Paraguay",
        "sv" to "El Salvador", "uy" to "Uruguay",
    )

    /** Classes whose name doesn't follow from their region and kind. */
    private val specialLabels: Map<String, String> = mapOf(
        "gb_dvla_dl" to "UK Driving Licence",
        "gb_dvla_dl_prov" to "UK Provisional Driving Licence",
        "ca_citizenship_card" to "Canadian Citizenship Card",
        "ca_dnd_ndi10" to "Canadian Forces ID",
        "ca_dnd_ndi20" to "Canadian Forces ID",
        "ca_dnd_ndi21" to "Canadian Forces ID",
        "ca_dnd_ndi75" to "Canadian Forces ID",
        "ca_firearms_license_new" to "Canadian Firearms Licence",
        "ca_firearms_license_old" to "Canadian Firearms Licence",
        "ca_indian_status_card" to "Status Card",
        "ca_nexus_card" to "NEXUS Card",
        "us_pr_card" to "US Permanent Resident Card",
        "ca_passport" to "Canadian Passport",
        "us_passport_book" to "US Passport",
        "us_passport_card" to "US Passport Card",
        "ca_pr_card" to "Canadian Permanent Resident Card",
        "ng_nin" to "Nigeria NIN Slip",
    )

    private val canadianRegions: Map<String, String> = mapOf(
        "ab" to "Alberta", "bc" to "British Columbia", "mb" to "Manitoba", "nb" to "New Brunswick",
        "nl" to "Newfoundland and Labrador", "nfl" to "Newfoundland and Labrador",
        "ns" to "Nova Scotia", "nt" to "Northwest Territories", "nu" to "Nunavut", "on" to "Ontario",
        "pe" to "Prince Edward Island", "pei" to "Prince Edward Island", "qc" to "Quebec",
        "sk" to "Saskatchewan", "yt" to "Yukon",
    )

    private val usRegions: Map<String, String> = mapOf(
        "al" to "Alabama", "ak" to "Alaska", "az" to "Arizona", "ar" to "Arkansas", "ca" to "California",
        "co" to "Colorado", "ct" to "Connecticut", "de" to "Delaware", "dc" to "District of Columbia",
        "fl" to "Florida", "ga" to "Georgia", "hi" to "Hawaii", "id" to "Idaho", "il" to "Illinois",
        "in" to "Indiana", "ia" to "Iowa", "ks" to "Kansas", "ky" to "Kentucky", "la" to "Louisiana",
        "me" to "Maine", "md" to "Maryland", "ma" to "Massachusetts", "mi" to "Michigan",
        "mn" to "Minnesota", "ms" to "Mississippi", "mo" to "Missouri", "mt" to "Montana",
        "ne" to "Nebraska", "nv" to "Nevada", "nh" to "New Hampshire", "nj" to "New Jersey",
        "nm" to "New Mexico", "ny" to "New York", "nc" to "North Carolina", "nd" to "North Dakota",
        "oh" to "Ohio", "ok" to "Oklahoma", "or" to "Oregon", "pa" to "Pennsylvania",
        "pr" to "Puerto Rico", "ri" to "Rhode Island", "sc" to "South Carolina", "sd" to "South Dakota",
        "tn" to "Tennessee",
        "tx" to "Texas", "ut" to "Utah", "vt" to "Vermont", "va" to "Virginia", "wa" to "Washington",
        "wv" to "West Virginia", "wi" to "Wisconsin", "wy" to "Wyoming",
    )
}
