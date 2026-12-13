# Keep all app components: manifest components without intent-filters are not
# covered by the AAPT-generated keep rules, and R8 strips them (SwitchReceiver
# is only reachable via explicit-component broadcasts).
-keep class com.inputswitch.app.** { *; }
