// Fork stub: stands in for a removed Google library and does nothing. See fork.gradle.
package com.google.mlkit.genai.schema.annotations

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
annotation class Generable(val description: String = "")

@Target(AnnotationTarget.PROPERTY, AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.SOURCE)
annotation class Guide(val description: String = "")
