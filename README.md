<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="doc/petwalk-dark.png">
    <img src="doc/petwalk.png" alt="petWALK" width="260">
  </picture>
</p>

<h1 align="center">petWALK Binding for openHAB</h1>

<p align="center">
  Control your <a href="https://www.petwalk.at">petWALK</a> pet door locally and see when your pets come and go.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/openHAB-5.2%20%7C%205.3-e64a19?logo=openhab&logoColor=white" alt="openHAB 5.2 | 5.3">
  <img src="https://img.shields.io/badge/Java-21-007396" alt="Java 21">
  <img src="https://img.shields.io/badge/License-EPL--2.0-blue" alt="License: EPL-2.0">
</p>

> [!NOTE]
> This is an unofficial, community-built binding. It is not affiliated with or endorsed by petWALK Solutions GmbH.

---

## Features

- 🚪 **Open and close the door** and switch the whole system on or off
- 🔁 **Live updates** of the door position and all settings, pushed by the door over your LAN, no polling
- 🎛️ **All modes and settings**: motion sensors, RFID, time schedule, brightness and rain sensor, open time, opening angle, sensitivities, LED brightness, volume
- 🐈 **Pets as things**, discovered automatically, with **presence** (at home or away) and passage triggers for your rules
- ☁️ **Cloud is optional**: everything except pet passages works without an internet connection
- 🔔 **Firmware update notice** from the petWALK cloud

## How It Works

```mermaid
flowchart LR
    subgraph LAN["Your home network"]
        OH["openHAB<br/>petWALK binding"]
        DOOR["petWALK door<br/>petWALK.control"]
    end
    CLOUD[("petWALK cloud<br/>optional")]

    OH -- "REST :8080<br/>open/close, modes" --> DOOR
    OH <-- "WebSocket :1234<br/>live state, settings" --> DOOR
    DOOR -. "pet passages" .-> CLOUD
    OH -. "HTTPS, every 60 s<br/>passages, firmware info" .-> CLOUD
```

The binding talks to the door directly. It uses the official local REST API, plus the local WebSocket that the petWALK app also uses. Only pet passages (who went in or out, and when) are stored in the petWALK cloud and nowhere else, so the binding can fetch them from there if you add your app login.

| What you get | Local only | With cloud login |
|---|:---:|:---:|
| Open/close the door, system on/off | ✅ | ✅ |
| Modes: motion sensors, RFID, time, brightness | ✅ | ✅ |
| Settings: open time, angle, sensitivity, LED, volume, schedule | ✅ | ✅ |
| Live door position | ✅ | ✅ |
| Pet discovery | ✅ | ✅ |
| Pet passages and presence | — | ✅ |
| Firmware update info | — | ✅ |

## Requirements

- A petWALK door with the **petWALK.control** module, firmware 1.1 or later
- openHAB **5.2** or **5.3**. openHAB 5.3 needs binding 1.1.0 or later; 1.0.0 runs on 5.2 only.
- The **local REST API enabled** on the door (see below)
- openHAB must reach the door on TCP **8080** (REST) and **1234** (WebSocket)
- Optional: your petWALK app login for pet passages and presence. Two-factor authentication isn't supported.

> [!WARNING]
> Both local ports accept commands **without any authentication**. Anyone on your network can open the door. Consider putting the door in a separate IoT network or VLAN.

## Installation

1. Download the latest `org.openhab.binding.petwalk-*.jar` from the [Releases](../../releases/latest) page.
2. Copy it into the `addons` folder of your openHAB installation, e.g. `/usr/share/openhab/addons/` (Debian/Ubuntu package) or `$OPENHAB_ADDONS`.
3. openHAB loads it automatically. To check, run `bundle:list | grep -i petwalk` in the openHAB console (`openhab-cli console`).

To update, replace the JAR with the new one.

The binding has its own version numbers (1.0.0, 1.1.0, …). They don't follow openHAB's version; the openHAB version you need is listed under [Requirements](#requirements).

## Setup

### 1. Enable the local REST API

In the petWALK app, open *your door → Advanced Settings → REST API* and switch it on. The same page shows the door's IP address. Give the door a fixed IP address in your router.

### 2. Add the door

In openHAB, go to *Settings → Things → + → petWALK Binding → petWALK Door* and enter the door's IP address. If you want pet passages, also fill in your petWALK app username and password in the *Cloud* section.

Or use a `.things` file, see [Full Example](#full-example).

### 3. Add your pets

The door's pets appear in the **Inbox** automatically, either from the door itself or from cloud events. Add them from there.

## Configuration

### Door (`door`)

**Local connection**

| Parameter | Default | Description |
|---|---|---|
| `host` | | IP address or host name of the door. Leave it empty to use cloud events only (no control). |
| `useWebSocket` | `true` | Use the local WebSocket for live updates and advanced settings |
| `pollInterval` | `15` | Seconds between connection checks. While the WebSocket is connected, the door pushes every change and is only re-read every 5 minutes. Without the WebSocket, the REST API is polled at this interval. |
| `restPort` / `wsPort` | `8080` / `1234` | Local ports (advanced) |

**Cloud (optional).** Leave these fields empty and the binding never contacts the cloud.

| Parameter | Default | Description |
|---|---|---|
| `cloudUsername` | | petWALK app username or e-mail |
| `cloudPassword` | | petWALK app password |
| `eventInterval` | `60` | Seconds between cloud event polls (minimum 30) |
| `historyDays` | `7` | Days of history loaded at start-up to restore pet presence (advanced) |
| `deviceId` | | Numeric cloud ID of the door. It's found automatically; set it only if the log asks you to (advanced). |
| `clientVersion` | `1.5.4` | App version sent to the cloud (advanced) |

Cloud problems don't take the door offline; they appear in the thing's status description. After a rejected login, the binding stops polling the cloud so your account can't get locked. Fix the credentials to start it again.

### Pet (`pet`)

| Parameter | Description |
|---|---|
| `petId` | Pet UUID. Discovery fills it in. |

Pet properties: `petId`, `name`, `species`, `rfidIndex` (the RFID memory slot of the pet's chip).

## Channels

The *Source* column shows where a value comes from:
**REST** = official local API, **WS** = local WebSocket (needs `useWebSocket=true`), **Cloud** = needs the cloud login.

### Door

**Control**

| Channel | Type | R/W | Source | Description |
|---|---|---|---|---|
| `control#door` | Switch | RW | REST | ON opens the door and keeps it open, OFF closes it |
| `control#door-state` | Contact | R | REST/WS | Door position |
| `control#system` | Switch | RW | REST | Turns the system on or off |

**Modes**

| Channel | Type | R/W | Source | Description |
|---|---|---|---|---|
| `modes#motion-in` | Switch | RW | REST | Motion sensor "in" |
| `modes#motion-out` | Switch | RW | REST | Motion sensor "out" |
| `modes#rfid` | Switch | RW | REST | RFID access control |
| `modes#time` | Switch | RW | REST | Time schedule |
| `modes#brightness-sensor` | Switch | RW | REST | Brightness sensor |
| `modes#rain-sensor` | Switch | RW | WS | Rain sensor (advanced) |
| `modes#mute` | Switch | RW | WS | Mute sounds (advanced) |

**Settings** (all advanced)

| Channel | Type | R/W | Source | Description |
|---|---|---|---|---|
| `settings#open-time` | Number:Time | RW | WS | How long the door stays open, 2–99 s |
| `settings#door-angle` | Number | RW | WS | Opening angle, 2–99 |
| `settings#sensitivity-in` / `sensitivity-out` | Dimmer | RW | WS | Motion sensor sensitivity |
| `settings#rain-sensitivity` | Dimmer | RW | WS | Rain sensor sensitivity |
| `settings#brightness-threshold` | Dimmer | RW | WS | Darkness sensor threshold |
| `settings#led-brightness` | Dimmer | RW | WS | LED brightness |
| `settings#volume` | Number | RW | WS | Signal volume, 0–4 |

**Time schedule** (all advanced)

| Channel | Type | R/W | Source | Description |
|---|---|---|---|---|
| `schedule#time-in-on` / `time-in-off` | String | RW | WS | Entry allowed from / until, `HH:mm` |
| `schedule#time-out-on` / `time-out-off` | String | RW | WS | Exit allowed from / until, `HH:mm` |

**Status**

| Channel | Type | R/W | Source | Description |
|---|---|---|---|---|
| `status#power-source` | String | R | WS | e.g. `mains` |
| `status#rain-state` | String | R | WS | Rain sensor state (advanced) |
| `status#error-code` / `alarm` | Number | R | WS | Error and alarm codes (advanced) |
| `status#update-available` | Switch | R | Cloud | A firmware update is available (advanced) |
| `status#target-firmware` | String | R | Cloud | Version of the available firmware (advanced) |

**Events**

| Channel | Type | R/W | Source | Description |
|---|---|---|---|---|
| `events#last-event` | String | R | Cloud | `open` / `close` / `online` / `offline` / `on` / `off` |
| `events#last-event-time` | DateTime | R | Cloud | Time of the last event |
| `events#last-pet` | String | R | Cloud | Pet of the last passage (`unknown` if not identified) |
| `events#last-direction` | String | R | Cloud | `IN` / `OUT` |
| `events#passage` | Trigger | | Cloud | Fires `IN` or `OUT` on every pet passage |

### Pet

| Channel | Type | Description |
|---|---|---|
| `presence` | Switch | ON if the last passage was inwards |
| `last-direction` | String | `IN` / `OUT` |
| `last-passage` | DateTime | Time of the last passage |
| `passage` | Trigger | Fires `IN` or `OUT` |
| `access-in` / `access-out` | String | Pet-specific access setting reported by the door, e.g. `always` (advanced) |

> [!IMPORTANT]
> **Presence needs RFID in both directions.** The door only knows which pet passed, and in which direction, when it reads the pet's chip. Openings triggered by the motion sensor show up in the cloud as a plain "door opened", without pet and without direction. If your pet leaves by motion sensor, its presence can't be tracked.

## Full Example

`petwalk.things`

```java
Bridge petwalk:door:terrace "Pet Door Terrace" [ host="192.168.1.50", cloudUsername="me@example.com", cloudPassword="secret" ] {
    Thing pet felix "Felix" [ petId="3f6a2c1e-8b4d-4e2a-9c71-5d0e8f2b6a14" ]   // petId: see the discovered thing
}
```

Local only, without cloud:

```java
Bridge petwalk:door:terrace "Pet Door Terrace" [ host="192.168.1.50" ]
```

`petwalk.items`

```java
Switch      PetDoor_Open     "Pet door open"          { channel="petwalk:door:terrace:control#door" }
Contact     PetDoor_State    "Pet door [%s]"          { channel="petwalk:door:terrace:control#door-state" }
Switch      PetDoor_Rfid     "RFID"                   { channel="petwalk:door:terrace:modes#rfid" }
Number:Time PetDoor_OpenTime "Open time [%d s]"       { channel="petwalk:door:terrace:settings#open-time" }
Switch      Felix_Home       "Felix at home"          { channel="petwalk:pet:terrace:felix:presence" }
DateTime    Felix_Passage    "Felix [%1$tH:%1$tM]"    { channel="petwalk:pet:terrace:felix:last-passage" }
```

`petwalk.rules`

```java
rule "Felix came home"
when
    Channel "petwalk:pet:terrace:felix:passage" triggered IN
then
    logInfo("petwalk", "Felix is back home")
end

rule "Log every passage, also of unknown pets"
when
    Channel "petwalk:door:terrace:events#passage" triggered
then
    logInfo("petwalk", "Pet passage: " + receivedEvent)
end
```

## Troubleshooting

Turn on more logging in the openHAB console:

```text
log:set DEBUG org.openhab.binding.petwalk     # pushed values, flags, cloud events
log:set TRACE org.openhab.binding.petwalk     # raw REST / WebSocket / cloud payloads
```

| Problem | What to check |
|---|---|
| Door stays OFFLINE | Is the REST API enabled in the app? Can openHAB reach `http://<door>:8080/states`? |
| Settings channels stay empty | `useWebSocket` must be on, and port 1234 must be reachable |
| No pet passages | Cloud login set? Check the door thing's status description for cloud errors. Passages arrive with up to `eventInterval` seconds delay. |
| Pet presence is wrong | See the note on RFID [above](#pet) |

### Protocol probe

[`tools/petwalk_probe.py`](tools/petwalk_probe.py) is a **read-only** Python script. It records what your door and the cloud send, which helps when a new firmware changes something:

```bash
python3 tools/petwalk_probe.py --host 192.168.1.50 --listen 300 --cloud-user me@example.com
```

While it listens, open and close the door in the app, let a pet pass in and out, and change a setting. The output folder contains personal data (pet names, serial number, IP address), so review it before you share it.

## Known Limitations

- Tested with firmware 0.1.48 (WebSocket protocol 2.0.0).
- The local WebSocket and the cloud API are undocumented. A firmware or app update may change them.
- Pet passages come only from the cloud and are polled (default every 60 s). It isn't known yet whether the door also pushes them on the local WebSocket.
- It's not confirmed whether "in/out" in the sensor and schedule names means the direction of travel or the sensor position. The channel names therefore follow the door's own keys.
- Not implemented on purpose: RFID learning and deletion, Wi-Fi settings, factory reset, and remote control via the cloud.

## Building from Source

You need JDK 21 and Maven 3.9 or later.

```bash
./build.sh          # or: mvn clean package
```

The JAR is written to `target/`. Use `org.openhab.binding.petwalk-<version>.jar`, not the `-sources` JAR.

The JAR is built against openHAB 5.2 and also runs on 5.3, because the binding uses the JDK HTTP and WebSocket client instead of openHAB's Jetty (Jetty 9 in 5.2, Jetty 12 in 5.3). To check that the code still compiles and passes the tests against openHAB 5.3, run:

```bash
mvn -P openhab-5.3 clean verify
```

**Releasing:** push a tag such as `v1.0.0`. GitHub Actions then builds the JAR with that version and attaches it to a new release.

## Contributing

Bug reports and pull requests are welcome. If your door behaves differently, a capture from the [protocol probe](#protocol-probe) helps a lot. Remove personal data first.

## Credits and License

- The protocol knowledge for the local WebSocket and the cloud API comes from the MIT-licensed [pypetwalk](https://github.com/p0l0/pypetwalk) project and from observing the official petWALK web app. No code was copied.
- This binding is licensed under the [Eclipse Public License 2.0](LICENSE), like openHAB itself.
- petWALK and the petWALK logo are registered trademarks of petWALK Solutions GmbH. They are used here only to name the supported product.
