# Hubitat drivers

Custom Hubitat Elevation drivers for RV and off-grid equipment.

| Driver | File | What it does |
|---|---|---|
| MagWeb Network Relay | [`drivers/MagWeb_Network_Relay.groovy`](drivers/MagWeb_Network_Relay.groovy) | Reads a Magnum Energy MagWeb (Lantronix XPort) over the local network: inverter, charger and battery monitor data. Includes XPort recovery and stale-data detection. |
| Cradlepoint Json Parser | [`drivers/Cradlepoint_Json_Parser.groovy`](drivers/Cradlepoint_Json_Parser.groovy) | Receives location/status JSON from a Cradlepoint router: GPS position, WAN, signal (RSSI), temperature and supply voltage; looks up the time zone. |
| Teltonika Json Parser | [`drivers/Teltonika_Json_Parser.groovy`](drivers/Teltonika_Json_Parser.groovy) | Same as the Cradlepoint parser, for Teltonika routers. |
| SnekTek Solar Module | [`drivers/SnekTek_Solar_Module.groovy`](drivers/SnekTek_Solar_Module.groovy) | Reads solar and battery data from a SnekTek module's `/cur_data` JSON endpoint. |
| Cradlepoint Local API (HTTP) [ASYNC] | [`drivers/Cradlepoint_Local_API_Async.groovy`](drivers/Cradlepoint_Local_API_Async.groovy) | Polls a Cradlepoint router's local REST API (`/api/...`) asynchronously: GPS, cellular signal, PoE/Ethernet port status and client counts. |
| Cradlepoint PoE Watchdog | [`drivers/Cradlepoint_PoE_Watchdog.groovy`](drivers/Cradlepoint_PoE_Watchdog.groovy) | Pings a device powered from a Cradlepoint PoE port and power-cycles that port once per outage. Exposes PoE state as a switch, plus online status and metrics. A 10-minute guard restarts the ping loop if it stalls. |
| Junctek KM-F Telnet Monitor | [`drivers/Junctek_KMF_Telnet_Monitor.groovy`](drivers/Junctek_KMF_Telnet_Monitor.groovy) | Reads a Junctek KM-F battery monitor's `:A=` stream over raw TCP: voltage, current, power, remaining Ah/kWh and state of charge. |

## Installing

1. In Hubitat, go to **Drivers code → New driver**.
2. Paste the driver source, or use **Import** with the file's raw GitHub URL, then click **Save**.
3. Create a virtual device (**Devices → Add device → Virtual**), pick the driver as its type, and fill in the preferences.

## MagWeb Network Relay notes

- The MagWeb's XPort must accept incoming connections on its data port (default `4020`). The driver opens a raw TCP socket and decodes the binary stream it receives.
- When the stream stalls, the driver re-runs the XPort setup menu's save-and-exit (telnet port `9999`), which resets the XPort.
- `DataStale` becomes `true` when packets keep arriving but none of the readings change for 15 minutes. That happens when the MagWeb loses the Magnum network and keeps replaying its last snapshot. The packet's 16-bit sequence counter (bytes 6–7) and checksum are ignored in that comparison. `LastChange` records the last real change.
- The **Run XPort recovery when data is stale** preference (off by default) runs the recovery at most once an hour while the data is stale.

## License

Apache License 2.0; see the header of each driver.
