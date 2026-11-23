# Lab of section 8: one way to do it

Two changes make `LabReaderTest` pass.

1. `Reader.java` in this folder replaces
   `nimbus-assistant/src/main/java/mobile/nimbus/assistant/policy/Reader.java`. It has a third
   reader, `SUPERVISOR`, who may read the audiences `PUBLIC`, `INTERNAL` and `SUPERVISOR`, and a
   method `isKnown` that says whether any reader may read a given audience.

2. In `PolicyDocument.parse`, before the document is built:

   ```java
   String audience = required(about, "audience");
   if (!Reader.isKnown(audience)) {
       // A misspelled audience would hide the document from every reader, and nobody would be told.
       throw new IllegalArgumentException("no reader may read the audience " + audience);
   }
   ```

Neither search was touched. Both take the audiences from the reader, so a new reader needs no
new filter. That is the reason the filter was written once, in the search, and not at each caller.
