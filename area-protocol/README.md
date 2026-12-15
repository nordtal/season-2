# area-protocol

Shared wire codec and polygon geometry for the `nordtal:areas` plugin message channel between `smp` and `bridge-mod`.

The module depends only on the JDK and JSpecify. Both `smp` and `bridge-mod` bundle its classes so the server and client share one wire format and one self-intersection check.
