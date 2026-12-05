# R8 rules that ship in the deepidv AAR and apply to the host app's build.
#
# There are none, on purpose. The UI module uses no reflection, and CameraX,
# ML Kit face detection and Compose ship their own rules inside their
# artifacts (ML Kit's keep its native methods and the classes it loads by
# name). deepidv-core carries its own file for the networking and wire types.
#
# The demo app's tools/check-r8.sh builds a minified host (R8 full mode,
# proguard-android-optimize.txt, no host rules) and proves this. Add a rule
# here only when that check or a device run shows one is missing, with a
# comment saying what breaks without it.
