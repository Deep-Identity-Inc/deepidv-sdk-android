# R8 rules that ship in the deepidv-core AAR and apply to the host app's build.
#
# There are none, on purpose. The SDK uses no reflection, and its dependencies
# ship their own rules inside their artifacts:
#   - kotlinx-serialization keeps the companion serializer() of every
#     @Serializable class. The SDK does not even rely on that: each of its
#     serializers is reached by a direct reference the compiler plugin writes,
#     which R8 keeps and renames together with the serializer.
#   - OkHttp ships the -dontwarn rules for its optional platforms.
#
# The demo app's tools/check-r8.sh builds a minified host (R8 full mode,
# proguard-android-optimize.txt, no host rules) and proves this. Add a rule
# here only when that check or a device run shows one is missing, with a
# comment saying what breaks without it.
