package com.deepidv.classifier

import com.deepidv.InternalDeepIDVApi

/**
 * The document groups an applicant can pick, by their name on the wire as the
 * classifier logs it. A `when` over this should carry an `else` branch.
 */
@InternalDeepIDVApi
enum class DocumentGroup(val wireValue: String) {
    DRIVERS_LICENCE("dl"),
    PASSPORT("passport"),
    NATIONAL("national"),
    PERMANENT_RESIDENT("pr"),
    MILITARY("military"),
    FIREARM("firearm"),
}
