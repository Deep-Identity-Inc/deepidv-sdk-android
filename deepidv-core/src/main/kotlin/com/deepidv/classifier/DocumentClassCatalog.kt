package com.deepidv.classifier

import com.deepidv.DocumentType
import com.deepidv.InternalDeepIDVApi

/**
 * The broad kind of a classifier document class.
 *
 * The capture screen names a recognised document by its region and kind
 * ("Ontario Driver's License"), built from the class id; see [DocumentClassLabels].
 */
@InternalDeepIDVApi
enum class DocumentClassKind {
    DRIVERS_LICENCE,
    ID_CARD,
    HEALTH_CARD,

    /** Federal or special-purpose cards: citizenship, forces, firearms, PR, NEXUS. */
    FEDERAL,
    PASSPORT,
}

/** How much evidence it takes to block a health card. */
@InternalDeepIDVApi
enum class HealthPolicy {
    /**
     * A driver's licence, an ID card or no known pick: a health card looks like
     * one, so the classifier's vote counts. Blocked when the classifier names it
     * or the vote is strong; a weak vote, or a health card merely leading the
     * vote window, holds auto-capture.
     */
    STRICT,

    /**
     * Any other pick: only the classifier naming a health card blocks it, and
     * health-card votes aren't counted.
     */
    API_ONLY,
}

/**
 * The classifier's document classes, mapped to their kind and group.
 *
 * An id that isn't listed (a class added to the model after this table) maps to
 * `null`. That is safe: an unknown id can't be confirmed by a vote, only by the
 * classifier naming it on consecutive frames, and it never flips the
 * upside-down check.
 */
@InternalDeepIDVApi
object DocumentClassCatalog {
    /**
     * The classes of catalogue split v20261121 (classifier v17). `no_id` is left
     * out: it is not a document.
     */
    // split v20261121 + v17
    val kinds: Map<String, DocumentClassKind> = mapOf(
        "ca_ab_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "ca_ab_dl_2026" to DocumentClassKind.DRIVERS_LICENCE,
        "ca_ab_id" to DocumentClassKind.ID_CARD,
        "ca_bc_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "ca_bc_dl_bcsc" to DocumentClassKind.DRIVERS_LICENCE,
        "ca_bc_id" to DocumentClassKind.HEALTH_CARD,
        "ca_citizenship_card" to DocumentClassKind.FEDERAL,
        "ca_dnd_ndi10" to DocumentClassKind.FEDERAL,
        "ca_dnd_ndi20" to DocumentClassKind.FEDERAL,
        "ca_dnd_ndi21" to DocumentClassKind.FEDERAL,
        "ca_dnd_ndi75" to DocumentClassKind.FEDERAL,
        "ca_firearms_license_new" to DocumentClassKind.FEDERAL,
        "ca_firearms_license_old" to DocumentClassKind.FEDERAL,
        "ca_indian_status_card" to DocumentClassKind.FEDERAL,
        "ca_mb_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "ca_mb_hc" to DocumentClassKind.HEALTH_CARD,
        "ca_mb_id" to DocumentClassKind.ID_CARD,
        "ca_nexus_card" to DocumentClassKind.FEDERAL,
        "ca_nfl_hc" to DocumentClassKind.HEALTH_CARD,
        "ca_ns_hc" to DocumentClassKind.HEALTH_CARD,
        "ca_ns_id" to DocumentClassKind.ID_CARD,
        "ca_on_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "ca_on_hc" to DocumentClassKind.HEALTH_CARD,
        "ca_pei_hc" to DocumentClassKind.HEALTH_CARD,
        "ca_qc_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "ca_qc_hc" to DocumentClassKind.HEALTH_CARD,
        "ca_sk_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "ca_sk_hc" to DocumentClassKind.HEALTH_CARD,
        "gb_dvla_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "gb_dvla_dl_prov" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ak_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ar_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_az_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ca_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_co_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ct_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_dc_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_de_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_fl_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ga_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_hi_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ia_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_id_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_il_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_in_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ks_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ky_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_la_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ma_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_md_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_me_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_mi_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_mn_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_mo_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ms_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_mt_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_nc_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_nd_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ne_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_nh_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_nj_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_nm_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_nv_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ny_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_oh_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ok_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_or_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_pa_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_pr_card" to DocumentClassKind.FEDERAL,
        "us_ri_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_sc_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_sd_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_tn_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_tx_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_ut_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_va_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_vt_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_wa_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_wi_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_wv_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_wy_dl" to DocumentClassKind.DRIVERS_LICENCE,
        // Added with classifier v17 (split v20261121-b2d4795b).
        "ar_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "ar_id" to DocumentClassKind.ID_CARD,
        "bo_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "bo_id" to DocumentClassKind.ID_CARD,
        "br_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "br_id" to DocumentClassKind.ID_CARD,
        "ca_pr_card" to DocumentClassKind.FEDERAL,
        "cl_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "cl_id" to DocumentClassKind.ID_CARD,
        "co_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "co_id" to DocumentClassKind.ID_CARD,
        "cr_id" to DocumentClassKind.ID_CARD,
        "cu_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "cu_id" to DocumentClassKind.ID_CARD,
        "do_id" to DocumentClassKind.ID_CARD,
        "ec_id" to DocumentClassKind.ID_CARD,
        "gb_passport" to DocumentClassKind.PASSPORT,
        "gt_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "gt_id" to DocumentClassKind.ID_CARD,
        "hn_id" to DocumentClassKind.ID_CARD,
        "ng_nin" to DocumentClassKind.FEDERAL,
        "pa_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "pa_id" to DocumentClassKind.ID_CARD,
        "pe_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "pe_id" to DocumentClassKind.ID_CARD,
        "py_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "py_id" to DocumentClassKind.ID_CARD,
        "sv_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "us_passport_card" to DocumentClassKind.PASSPORT,
        "us_pr_dl" to DocumentClassKind.DRIVERS_LICENCE,
        "uy_id" to DocumentClassKind.ID_CARD,
        "ca_passport" to DocumentClassKind.PASSPORT,
        "us_passport_book" to DocumentClassKind.PASSPORT,
    )

    /** Ids outside DRIVERS_LICENCE and ID_CARD that still count as national ID. */
    private val nationalExtras: Set<String> = setOf(
        "ca_citizenship_card",
        "ca_indian_status_card",
        "ca_nexus_card",
        "ng_nin",
    )

    fun kind(id: String): DocumentClassKind? = kinds[id]

    /**
     * The group a class belongs to, or `null` for an unknown class. The first
     * rule that matches wins, in the same order as the web capture.
     */
    fun groupOf(id: String): DocumentGroup? {
        val kind = kinds[id] ?: return null
        if (kind == DocumentClassKind.DRIVERS_LICENCE) return DocumentGroup.DRIVERS_LICENCE
        if ("passport" in id) return DocumentGroup.PASSPORT
        if (kind == DocumentClassKind.ID_CARD ||
            kind == DocumentClassKind.HEALTH_CARD ||
            id in nationalExtras
        ) {
            return DocumentGroup.NATIONAL
        }
        if ("pr_card" in id) return DocumentGroup.PERMANENT_RESIDENT
        if (id.startsWith("ca_dnd_")) return DocumentGroup.MILITARY
        if (id.startsWith("ca_firearms_license")) return DocumentGroup.FIREARM
        return null
    }

    /** Whether a class is a health card, which is never accepted as ID. */
    fun isHealthCard(id: String): Boolean = kinds[id] == DocumentClassKind.HEALTH_CARD

    /**
     * Whether the classifier naming [id] while [picked] was chosen is the ID card /
     * driver's licence confusion, either way round. The two look alike and some
     * licences have no class of their own, so it isn't worth telling the user
     * they hold the wrong document.
     */
    fun isIdCardLicenceMixup(id: String, picked: DocumentGroup?): Boolean {
        val kind = kinds[id]
        return (picked == DocumentGroup.DRIVERS_LICENCE && kind == DocumentClassKind.ID_CARD) ||
            (picked == DocumentGroup.NATIONAL && kind == DocumentClassKind.DRIVERS_LICENCE)
    }

    /** The group a picked [DocumentType] scans as, or `null` when there is none. */
    fun groupFor(type: DocumentType): DocumentGroup? = when (type) {
        DocumentType.DRIVERS_LICENSE -> DocumentGroup.DRIVERS_LICENCE
        DocumentType.ID_CARD -> DocumentGroup.NATIONAL
        DocumentType.PASSPORT -> DocumentGroup.PASSPORT
        DocumentType.AUTO -> null
    }

    /**
     * The health-card policy for a picked [DocumentType]: strict for licences, ID
     * cards and no pick; API-only for everything else.
     */
    fun healthPolicy(type: DocumentType): HealthPolicy = when (type) {
        DocumentType.DRIVERS_LICENSE, DocumentType.ID_CARD, DocumentType.AUTO -> HealthPolicy.STRICT
        DocumentType.PASSPORT -> HealthPolicy.API_ONLY
    }
}
