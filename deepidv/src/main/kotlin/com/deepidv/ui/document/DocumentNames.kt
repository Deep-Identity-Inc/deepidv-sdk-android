package com.deepidv.ui.document

import com.deepidv.R
import com.deepidv.classifier.DocumentClassKind
import com.deepidv.classifier.DocumentClassLabels
import com.deepidv.ui.localization.UiText

/**
 * Document names on screen, in the SDK's language: "Ontario Driver's License", or in
 * Spanish "Licencia de conducir (Ontario)" (the shared pattern reorders the parts).
 * iOS `DocumentNames`.
 */
internal object DocumentNames {
    /** What the classifier recognised, or `null` for an unknown class. */
    fun label(id: String): UiText? = when (val name = DocumentClassLabels.name(id)) {
        null -> null
        is DocumentClassLabels.Name.Special -> nameText(name.label)
        is DocumentClassLabels.Name.Regional ->
            UiText.Res(R.string.deepidv_fmt_fmt, listOf(nameText(name.region), title(name.kind)))
        is DocumentClassLabels.Name.Kind -> title(name.kind)
    }

    /** A kind of document as a title: "Driver's License". */
    fun title(kind: DocumentClassKind): UiText = UiText.Res(
        when (kind) {
            DocumentClassKind.DRIVERS_LICENCE -> R.string.deepidv_drivers_license_title
            DocumentClassKind.ID_CARD -> R.string.deepidv_id_card_title
            DocumentClassKind.HEALTH_CARD -> R.string.deepidv_health_card_title
            DocumentClassKind.FEDERAL -> R.string.deepidv_government_id
            DocumentClassKind.PASSPORT -> R.string.deepidv_passport
        },
    )

    private fun nameText(english: String): UiText =
        UiText.Res(nameResources.getValue(english))

    /** Every English name [DocumentClassLabels] can return, by its generated string resource. */
    internal val nameResources: Map<String, Int> = mapOf(
        "UK" to R.string.deepidv_uk,
        "Argentina" to R.string.deepidv_argentina,
        "Bolivia" to R.string.deepidv_bolivia,
        "Brazil" to R.string.deepidv_brazil,
        "Chile" to R.string.deepidv_chile,
        "Colombia" to R.string.deepidv_colombia,
        "Costa Rica" to R.string.deepidv_costa_rica,
        "Cuba" to R.string.deepidv_cuba,
        "Dominican Republic" to R.string.deepidv_dominican_republic,
        "Ecuador" to R.string.deepidv_ecuador,
        "Guatemala" to R.string.deepidv_guatemala,
        "Honduras" to R.string.deepidv_honduras,
        "Panama" to R.string.deepidv_panama,
        "Peru" to R.string.deepidv_peru,
        "Paraguay" to R.string.deepidv_paraguay,
        "El Salvador" to R.string.deepidv_el_salvador,
        "Uruguay" to R.string.deepidv_uruguay,
        "UK Driving Licence" to R.string.deepidv_uk_driving_licence,
        "UK Provisional Driving Licence" to R.string.deepidv_uk_provisional_driving_licence,
        "Canadian Citizenship Card" to R.string.deepidv_canadian_citizenship_card,
        "Canadian Forces ID" to R.string.deepidv_canadian_forces_id,
        "Canadian Firearms Licence" to R.string.deepidv_canadian_firearms_licence,
        "Status Card" to R.string.deepidv_status_card,
        "NEXUS Card" to R.string.deepidv_nexus_card,
        "US Permanent Resident Card" to R.string.deepidv_us_permanent_resident_card,
        "Canadian Passport" to R.string.deepidv_canadian_passport,
        "US Passport" to R.string.deepidv_us_passport,
        "US Passport Card" to R.string.deepidv_us_passport_card,
        "Canadian Permanent Resident Card" to R.string.deepidv_canadian_permanent_resident_card,
        "Nigeria NIN Slip" to R.string.deepidv_nigeria_nin_slip,
        "Alberta" to R.string.deepidv_alberta,
        "British Columbia" to R.string.deepidv_british_columbia,
        "Manitoba" to R.string.deepidv_manitoba,
        "New Brunswick" to R.string.deepidv_new_brunswick,
        "Newfoundland and Labrador" to R.string.deepidv_newfoundland_and_labrador,
        "Nova Scotia" to R.string.deepidv_nova_scotia,
        "Northwest Territories" to R.string.deepidv_northwest_territories,
        "Nunavut" to R.string.deepidv_nunavut,
        "Ontario" to R.string.deepidv_ontario,
        "Prince Edward Island" to R.string.deepidv_prince_edward_island,
        "Quebec" to R.string.deepidv_quebec,
        "Saskatchewan" to R.string.deepidv_saskatchewan,
        "Yukon" to R.string.deepidv_yukon,
        "Alabama" to R.string.deepidv_alabama,
        "Alaska" to R.string.deepidv_alaska,
        "Arizona" to R.string.deepidv_arizona,
        "Arkansas" to R.string.deepidv_arkansas,
        "California" to R.string.deepidv_california,
        "Colorado" to R.string.deepidv_colorado,
        "Connecticut" to R.string.deepidv_connecticut,
        "Delaware" to R.string.deepidv_delaware,
        "District of Columbia" to R.string.deepidv_district_of_columbia,
        "Florida" to R.string.deepidv_florida,
        "Georgia" to R.string.deepidv_georgia,
        "Hawaii" to R.string.deepidv_hawaii,
        "Idaho" to R.string.deepidv_idaho,
        "Illinois" to R.string.deepidv_illinois,
        "Indiana" to R.string.deepidv_indiana,
        "Iowa" to R.string.deepidv_iowa,
        "Kansas" to R.string.deepidv_kansas,
        "Kentucky" to R.string.deepidv_kentucky,
        "Louisiana" to R.string.deepidv_louisiana,
        "Maine" to R.string.deepidv_maine,
        "Maryland" to R.string.deepidv_maryland,
        "Massachusetts" to R.string.deepidv_massachusetts,
        "Michigan" to R.string.deepidv_michigan,
        "Minnesota" to R.string.deepidv_minnesota,
        "Mississippi" to R.string.deepidv_mississippi,
        "Missouri" to R.string.deepidv_missouri,
        "Montana" to R.string.deepidv_montana,
        "Nebraska" to R.string.deepidv_nebraska,
        "Nevada" to R.string.deepidv_nevada,
        "New Hampshire" to R.string.deepidv_new_hampshire,
        "New Jersey" to R.string.deepidv_new_jersey,
        "New Mexico" to R.string.deepidv_new_mexico,
        "New York" to R.string.deepidv_new_york,
        "North Carolina" to R.string.deepidv_north_carolina,
        "North Dakota" to R.string.deepidv_north_dakota,
        "Ohio" to R.string.deepidv_ohio,
        "Oklahoma" to R.string.deepidv_oklahoma,
        "Oregon" to R.string.deepidv_oregon,
        "Pennsylvania" to R.string.deepidv_pennsylvania,
        "Puerto Rico" to R.string.deepidv_puerto_rico,
        "Rhode Island" to R.string.deepidv_rhode_island,
        "South Carolina" to R.string.deepidv_south_carolina,
        "South Dakota" to R.string.deepidv_south_dakota,
        "Tennessee" to R.string.deepidv_tennessee,
        "Texas" to R.string.deepidv_texas,
        "Utah" to R.string.deepidv_utah,
        "Vermont" to R.string.deepidv_vermont,
        "Virginia" to R.string.deepidv_virginia,
        "Washington" to R.string.deepidv_washington,
        "West Virginia" to R.string.deepidv_west_virginia,
        "Wisconsin" to R.string.deepidv_wisconsin,
        "Wyoming" to R.string.deepidv_wyoming,    )
}
