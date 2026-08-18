package com.deepidv

/**
 * Marks a declaration that exists only so the SDK's own UI module can reach it.
 *
 * Kotlin's `internal` does not cross a Gradle module boundary and there is no
 * package-private visibility to fall back on, so a handful of members have to be
 * `public` on the bytecode for `:deepidv` to call them. This annotation is the
 * idiomatic way to say that out loud: the compiler refuses the call outright
 * unless the caller opts in, which no host has any reason to do.
 *
 * Nothing marked here is supported. It is undocumented, absent from the README,
 * and free to change shape in any release.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "Internal deepidv API used by the SDK's own UI module; not stable for hosts.",
)
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.CONSTRUCTOR,
)
annotation class InternalDeepIDVApi
