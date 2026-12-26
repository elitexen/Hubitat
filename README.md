# Hubitat drivers

Custom Hubitat Elevation drivers for RV and off-grid equipment.

| Driver | File | What it does |
|---|---|---|
| MagWeb Network Relay | [`drivers/MagWeb_Network_Relay.groovy`](drivers/MagWeb_Network_Relay.groovy) | Reads a Magnum Energy MagWeb (Lantronix XPort) over the local network: inverter, charger and battery monitor data. Includes XPort recovery and stale-data detection. |
| Cradlepoint Json Parser | [`drivers/Cradlepoint_Json_Parser.groovy`](drivers/Cradlepoint_Json_Parser.groovy) | Receives location/status JSON from a Cradlepoint router: GPS position, WAN, signal (RSSI), temperature and supply voltage; looks up the time zone. |
| Teltonika Json Parser | [`drivers/Teltonika_Json_Parser.groovy`](drivers/Teltonika_Json_Parser.groovy) | Same as the Cradlepoint parser, for Teltonika routers. |
| SnekTek Solar Module | [`drivers/SnekTek_Solar_Module.groovy`](drivers/SnekTek_Solar_Module.groovy) | Reads solar and battery data from a SnekTek module's `/cur_data` JSON page, with the stock firmware or its ESPHome replacement. Reports offline and stale data. |
| Cradlepoint Local API (HTTP) [ASYNC] | [`drivers/Cradlepoint_Local_API_Async.groovy`](drivers/Cradlepoint_Local_API_Async.groovy) | Polls a Cradlepoint router's local REST API (`/api/...`) asynchronously: GPS, cellular signal, PoE/Ethernet port status and client counts. |
| Cradlepoint PoE Watchdog | [`drivers/Cradlepoint_PoE_Watchdog.groovy`](drivers/Cradlepoint_PoE_Watchdog.groovy) | Pings a device powered from a Cradlepoint PoE port and power-cycles that port once per outage. Exposes PoE state as a switch, plus online status and metrics. A 10-minute guard restarts the ping loop if it stalls. |
| Junctek KM-F Telnet Monitor | [`drivers/Junctek_KMF_Telnet_Monitor.groovy`](drivers/Junctek_KMF_Telnet_Monitor.groovy) | Reads a Junctek KM-F battery monitor's `:A=` stream over raw TCP: voltage, current, power, remaining Ah/kWh and state of charge. |

## Installing

1. In Hubitat, go to **Drivers code → New driver**.
2. Paste the driver source, or use **Import** with the file's raw GitHub URL, then click **Save**.
3. Create a virtual device (**Devices → Add device → Virtual**), pick the driver as its type, and fill in the preferences.

## MagWeb Network Relay notes

- The MagWeb's XPort must accept incoming connections on its data port (default `4020`). The driver opens a raw TCP socket and decodes the binary stream it receives. It reassembles the stream into whole 127-byte frames: they start with `23 4D` (`#M`), and byte 4 holds the frame length. A fragment is never decoded as if it were a frame.
- **Battery monitor (BMK) check.** When no ME-BMK is on the Magnum network, the MagWeb still sends the BMK block, filled with leftover memory (for example 190.24 V, 186 %, ‑3175.5 A). The driver accepts the block only if the state of charge is 0–100 % and the BMK voltage agrees with the inverter's DC volts (within 2 V or 15 %). Otherwise it does three things:
  - sets `BmkStatus` to `not present`;
  - publishes the inverter's DC volts as `voltage`, with `VoltageSource` `Inverter`;
  - clears `battery`, `current`, `power`, `energy` and `RemainingAh`, and sets `EnergyRate` to `BMK not present`.
- Bytes 8–19 are per-device network status. `FF` means the device is not on the network. Bytes 10 (inverter) and 15 (remote) change on every packet. They show up in state as `networkStatus`. Bytes 57–58 are the ARC remote's clock (`RemoteTime`).
- `DataStale` becomes `true` in two cases:
  - packets keep arriving but none of the readings change for 15 minutes. That happens when the MagWeb loses the Magnum network and keeps replaying its last snapshot. The comparison ignores the sequence counter (bytes 6–7), the network status bytes (8–19) and the checksum. The ARC clock changes the data once a minute, so healthy data never looks stale. `LastChange` is published at most every 5 minutes; `state.lastChangeAt` has the exact time.
  - no packets arrive for 10 minutes.
- When packets stop, the driver reconnects the socket after 2 minutes, then backs off: 4, 8, then 15 minutes between attempts.
- The **Run XPort recovery** preference is off by default. When it is on, the driver runs the XPort setup menu's save-and-exit (telnet port `9999`), which resets the XPort. It does this at most once an hour, while the stream is stopped or the data is stale.
- **Hub throttling.** While the hub flags the device for "excessive hub load", Hubitat throws `LimitExceededException` from `sendEvent()`. The driver catches it and logs it at most every 10 minutes. It keeps its receive time in memory, so the heartbeat does not mistake the throttling for a dead stream. A hub reboot clears the throttling.
- `updated()`, `configure()` and `initialize()` reset only the connection tracking. They no longer clear every attribute, which happened on each hub boot. The **clearState** command still does a full wipe.
- The MagWeb on the RV network is the XPort at `192.168.1.11` (MAC `00:80:A3:…`). `10.10.10.11` is the Junctek KM-F's Wi-Fi module.

## SnekTek Solar Module notes

- Version 2 keeps every reading of the first version (`BatteryVolt`, `SolarWatt`, `SolarWattToday` and so on) and adds Hubitat's standard names, so Home Assistant and other apps pick them up: `voltage` and `amperage` (battery), `power` (solar), `energy` (lifetime solar kWh), `temperature`, `humidity`, `pressure` and `illuminance`.
- `battery` still shows solar output as a percentage of **Max solar watts**. A preference switches it to the battery's state of charge, which is also in `BatterySoC`.
- `healthStatus` becomes `offline` after 6 failed polls in a row. `DataStale` becomes `true` when the module is offline, or when it answers but its charge controller has been silent for a minute. Readings are not updated while the data is stale.

## License

Apache License 2.0; see the header of each driver.
