# LiteRT-LM (on-device language models): its native code calls back into these classes by name.
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.ai.edge.litertlm.**
