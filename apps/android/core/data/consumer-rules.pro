# kotlinx.serialization: keep generated serializers of API models.
-keepclassmembers @kotlinx.serialization.Serializable class co.ke.pharmatrack.data.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class co.ke.pharmatrack.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
