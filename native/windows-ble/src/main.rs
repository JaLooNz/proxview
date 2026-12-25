//! Bluetooth LE of Windows for ProxView. A program of its own: what goes wrong in here does not take the app along, and
//! the app needs no library for it.
//!
//!   proxview-ble scan
//!       lines on standard output: DEVICE <address> <rssi> <1: has the service of the module> <name>
//!       PROBLEM <text>. Ends when standard input does
//!   proxview-ble connect <address>
//!       frames on standard output: type (1 byte), length (4, little endian), data.
//!         I  what it is doing, text        O  open, data can go both ways
//!         D  data of the device            E  why it ended, text
//!       frames on standard input: length (4, little endian), data for the device. Ends when standard input does
//!
//! It pairs with nothing. The wireless module of a Proxmark 5 refuses pairing unless that was switched on.

use std::collections::HashMap;
use std::io::{Read, Write};
use std::sync::mpsc::{channel, Sender};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use windows::core::{Result, GUID};
use windows::Devices::Bluetooth::Advertisement::{
    BluetoothLEAdvertisementReceivedEventArgs, BluetoothLEAdvertisementWatcher,
    BluetoothLEAdvertisementWatcherStoppedEventArgs, BluetoothLEScanningMode,
};
use windows::Devices::Bluetooth::GenericAttributeProfile::{
    GattCharacteristic, GattClientCharacteristicConfigurationDescriptorValue, GattCommunicationStatus, GattDeviceService,
    GattSession, GattValueChangedEventArgs, GattWriteOption,
};
use windows::Devices::Bluetooth::{
    BluetoothAdapter, BluetoothCacheMode, BluetoothConnectionStatus, BluetoothError, BluetoothLEDevice,
    BluetoothLEPreferredConnectionParameters,
};
use windows::Devices::Enumeration::DeviceInformation;
use windows::Foundation::{IReference, TypedEventHandler};
use windows::Storage::Streams::{DataReader, DataWriter};

const SERVICE: GUID = GUID::from_u128(0x0000ae86_0000_1000_8000_00805f9b34fb);
const DATA: GUID = GUID::from_u128(0x0000ae88_0000_1000_8000_00805f9b34fb);

const PAIRED: &str = "Windows has this device in its Bluetooth settings. Remove it there, ProxView connects without pairing";
const NEEDS_PAIRING: &str = "The module asks for pairing. Switch that off over USB with `pm5 bwm ble pairing --off`, or add the device in the Bluetooth settings of Windows with its passkey";

enum Event {
    Data(Vec<u8>),
    /// The device is gone, or the app is
    Lost,
    Closed,
    Write(Vec<u8>),
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let code = match args.get(1).map(String::as_str) {
        Some("scan") => scan(),
        Some("connect") if args.len() == 3 => match u64::from_str_radix(&args[2], 16) {
            Ok(address) => connect(address),
            Err(_) => 2,
        },
        _ => {
            eprintln!("proxview-ble scan | connect <address>");
            2
        }
    };
    // threads that wait for standard input do not matter any more
    std::process::exit(code);
}

fn line(text: &str) {
    let mut out = std::io::stdout().lock();
    // the app is gone
    if writeln!(out, "{text}").and_then(|_| out.flush()).is_err() {
        std::process::exit(0);
    }
}

fn frame(kind: u8, data: &[u8]) {
    let mut head = [0u8; 5];
    head[0] = kind;
    head[1..].copy_from_slice(&(data.len() as u32).to_le_bytes());
    let mut out = std::io::stdout().lock();
    if out.write_all(&head).and_then(|_| out.write_all(data)).and_then(|_| out.flush()).is_err() {
        std::process::exit(0);
    }
}

/// Null if there is no Bluetooth or it is switched off.
fn adapter_problem() -> Option<String> {
    let adapter = match BluetoothAdapter::GetDefaultAsync().and_then(|a| a.get()) {
        Ok(a) => a,
        Err(_) => return Some("This computer has no Bluetooth, or it is switched off in the settings of Windows".into()),
    };
    match adapter.IsLowEnergySupported() {
        Ok(true) => None,
        _ => Some("The Bluetooth of this computer is too old, it has no Bluetooth LE".into()),
    }
}

// ---------------------------------------------------------------------------------------------------------------- scan

#[derive(Default, Clone, PartialEq)]
struct Found {
    name: String,
    service: bool,
}

fn scan() -> i32 {
    if let Some(p) = adapter_problem() {
        line(&format!("PROBLEM {p}"));
        return 1;
    }
    if let Err(e) = run_scan() {
        line(&format!("PROBLEM {}", e.message()));
        return 1;
    }
    0
}

fn run_scan() -> Result<()> {
    let found: Arc<Mutex<HashMap<u64, Found>>> = Arc::default();

    // A device that Windows holds a connection to does not advertise. It accepts one connection, so it would be invisible
    for (address, name) in connected().unwrap_or_default() {
        line(&format!("DEVICE {address:012X} 0 0 {name}"));
    }

    let watcher = BluetoothLEAdvertisementWatcher::new()?;
    // the scan response as well
    watcher.SetScanningMode(BluetoothLEScanningMode::Active)?;
    let list = found.clone();
    watcher.Received(&TypedEventHandler::<BluetoothLEAdvertisementWatcher, BluetoothLEAdvertisementReceivedEventArgs>::new(
        move |_, args| {
            if let Some(args) = args.as_ref() {
                advertisement(&list, args)?;
            }
            Ok(())
        },
    ))?;
    watcher.Stopped(&TypedEventHandler::<BluetoothLEAdvertisementWatcher, BluetoothLEAdvertisementWatcherStoppedEventArgs>::new(
        move |_, args| {
            if let Some(args) = args.as_ref() {
                let error = args.Error()?;
                if error != BluetoothError::Success {
                    line(&format!("PROBLEM The search ended. Is Bluetooth switched on? (error {})", error.0));
                    std::process::exit(1);
                }
            }
            Ok(())
        },
    ))?;
    watcher.Start()?;
    until_input_ends();
    watcher.Stop()
}

fn advertisement(list: &Mutex<HashMap<u64, Found>>, args: &BluetoothLEAdvertisementReceivedEventArgs) -> Result<()> {
    let address = args.BluetoothAddress()?;
    let rssi = args.RawSignalStrengthInDBm()?;
    let ad = args.Advertisement()?;
    let name = ad.LocalName()?.to_string_lossy();
    let service = ad.ServiceUuids()?.into_iter().any(|u| u == SERVICE);
    let mut list = list.lock().unwrap();
    let f = list.entry(address).or_default();
    let before = f.clone();
    if !name.is_empty() {
        f.name = name.replace(['\r', '\n'], " ");
    }
    f.service |= service;
    if *f != before {
        line(&format!("DEVICE {address:012X} {rssi} {} {}", f.service as u8, f.name));
    }
    Ok(())
}

fn connected() -> Result<Vec<(u64, String)>> {
    let filter = BluetoothLEDevice::GetDeviceSelectorFromConnectionStatus(BluetoothConnectionStatus::Connected)?;
    let mut out = Vec::new();
    for info in DeviceInformation::FindAllAsyncAqsFilter(&filter)?.get()? {
        let name = info.Name()?.to_string_lossy();
        // "BluetoothLE#BluetoothLE11:22:33:44:55:66-aa:bb:cc:dd:ee:ff"
        let id = info.Id()?.to_string_lossy();
        let hex: String = id.rsplit('-').next().unwrap_or("").chars().filter(|c| *c != ':').collect();
        if let Ok(address) = u64::from_str_radix(&hex, 16) {
            out.push((address, name));
        }
    }
    Ok(out)
}

fn until_input_ends() {
    let mut buffer = [0u8; 64];
    while matches!(std::io::stdin().read(&mut buffer), Ok(n) if n > 0) {}
}

// ------------------------------------------------------------------------------------------------------------- connect

struct Link {
    device: BluetoothLEDevice,
    session: GattSession,
    service: GattDeviceService,
    data: GattCharacteristic,
}

fn connect(address: u64) -> i32 {
    if let Some(p) = adapter_problem() {
        frame(b'E', p.as_bytes());
        return 1;
    }
    let (events, received) = channel();
    let link = match open(address, &events) {
        Ok(l) => l,
        Err(text) => {
            frame(b'E', text.as_bytes());
            return 1;
        }
    };
    frame(b'O', b"");
    std::thread::spawn({
        let events = events.clone();
        move || read_input(events)
    });

    let mut code = 0;
    for e in received {
        match e {
            Event::Data(d) => frame(b'D', &d),
            Event::Write(d) => {
                if let Err(text) = write(&link, &d) {
                    frame(b'E', text.as_bytes());
                    code = 1;
                    break;
                }
            }
            Event::Lost => {
                frame(b'E', b"The device is out of range or was switched off");
                code = 1;
                break;
            }
            Event::Closed => break,
        }
    }
    // Windows ends the connection when nobody uses it any more. Without this the module stays occupied for a while
    let _ = link.session.SetMaintainConnection(false);
    let _ = link.service.Close();
    let _ = link.session.Close();
    let _ = link.device.Close();
    code
}

fn read_input(events: Sender<Event>) {
    let mut input = std::io::stdin().lock();
    let mut head = [0u8; 4];
    while input.read_exact(&mut head).is_ok() {
        let n = u32::from_le_bytes(head) as usize;
        if n > 65536 {
            break;
        }
        let mut data = vec![0u8; n];
        if input.read_exact(&mut data).is_err() || events.send(Event::Write(data)).is_err() {
            break;
        }
    }
    let _ = events.send(Event::Closed);
}

fn text(what: &str) -> impl Fn(windows::core::Error) -> String + '_ {
    move |e| format!("{what}: {} (0x{:08X})", e.message(), e.code().0)
}

fn open(address: u64, events: &Sender<Event>) -> std::result::Result<Link, String> {
    frame(b'I', b"Looking for the device");
    let device = BluetoothLEDevice::FromBluetoothAddressAsync(address)
        .and_then(|a| a.get())
        .map_err(|_| "Windows does not know this device any more. Search again".to_string())?;
    let paired = device.DeviceInformation().and_then(|i| i.Pairing()).and_then(|p| p.IsPaired()).unwrap_or(false);

    let session = device
        .BluetoothDeviceId()
        .and_then(|id| GattSession::FromDeviceIdAsync(&id))
        .and_then(|a| a.get())
        .map_err(text("Windows opens no session"))?;
    // Windows connects by itself from here on, as soon as the device is heard
    session.SetMaintainConnection(true).map_err(text("Windows does not connect"))?;

    let service = find_service(&device, paired)?;
    frame(b'I', b"Connected, starting the data");
    let result = service
        .GetCharacteristicsForUuidWithCacheModeAsync(DATA, BluetoothCacheMode::Uncached)
        .and_then(|a| a.get())
        .map_err(text("The data channel cannot be read"))?;
    match result.Status().unwrap_or(GattCommunicationStatus::Unreachable) {
        GattCommunicationStatus::Success => {}
        GattCommunicationStatus::AccessDenied => return Err("Another program uses the device. Close it first".into()),
        s => return Err(refused("The data channel cannot be read", s, result.ProtocolError(), paired)),
    }
    let data = result
        .Characteristics()
        .and_then(|c| c.GetAt(0))
        .map_err(|_| "This device has no data channel of a Proxmark 5".to_string())?;

    let to = events.clone();
    data.ValueChanged(&TypedEventHandler::<GattCharacteristic, GattValueChangedEventArgs>::new(move |_, args| {
        if let Some(args) = args.as_ref() {
            let reader = DataReader::FromBuffer(&args.CharacteristicValue()?)?;
            let mut d = vec![0u8; reader.UnconsumedBufferLength()? as usize];
            reader.ReadBytes(&mut d)?;
            let _ = to.send(Event::Data(d));
        }
        Ok(())
    }))
    .map_err(text("The data cannot be received"))?;
    let result = data
        .WriteClientCharacteristicConfigurationDescriptorWithResultAsync(GattClientCharacteristicConfigurationDescriptorValue::Notify)
        .and_then(|a| a.get())
        .map_err(text("The data cannot be switched on"))?;
    let status = result.Status().unwrap_or(GattCommunicationStatus::Unreachable);
    if status != GattCommunicationStatus::Success {
        return Err(refused("The data cannot be switched on", status, result.ProtocolError(), paired));
    }

    let to = events.clone();
    device
        .ConnectionStatusChanged(&TypedEventHandler::<BluetoothLEDevice, windows::core::IInspectable>::new(move |d, _| {
            if let Some(d) = d.as_ref() {
                if d.ConnectionStatus()? == BluetoothConnectionStatus::Disconnected {
                    let _ = to.send(Event::Lost);
                }
            }
            Ok(())
        }))
        .map_err(text("The connection cannot be watched"))?;

    // Windows 11. Older ones do not have it, the module asks for a fast connection as well
    if let Ok(p) = BluetoothLEPreferredConnectionParameters::ThroughputOptimized() {
        let _ = device.RequestPreferredConnectionParameters(&p);
    }
    Ok(Link { device, session, service, data })
}

/// This is what makes Windows connect. The module advertises every 0.4 s when it saves power, one try can miss it.
fn find_service(device: &BluetoothLEDevice, paired: bool) -> std::result::Result<GattDeviceService, String> {
    let mut last = String::new();
    for i in 1..=4 {
        frame(b'I', format!("Connecting, try {i} of 4").as_bytes());
        match device.GetGattServicesForUuidWithCacheModeAsync(SERVICE, BluetoothCacheMode::Uncached).and_then(|a| a.get()) {
            Ok(result) => match result.Status().unwrap_or(GattCommunicationStatus::Unreachable) {
                GattCommunicationStatus::Success => {
                    return result
                        .Services()
                        .and_then(|s| s.GetAt(0))
                        .map_err(|_| "This device has no service of a Proxmark 5".to_string());
                }
                GattCommunicationStatus::Unreachable => {
                    last = "The device does not answer. Is it on, near, and not connected to a phone or another program? It takes one connection".into();
                    if paired {
                        last = format!("{last}. {PAIRED}");
                    }
                }
                s => last = refused("The services cannot be read", s, result.ProtocolError(), paired),
            },
            Err(e) => last = text("Windows does not connect")(e),
        }
        std::thread::sleep(Duration::from_millis(700));
    }
    Err(last)
}

fn refused(what: &str, status: GattCommunicationStatus, protocol: Result<IReference<u8>>, paired: bool) -> String {
    let error = protocol.and_then(|p| p.Value()).unwrap_or(0);
    // 5 insufficient authentication, 8 authorization, 12 key size, 15 encryption
    if [5, 8, 12, 15].contains(&error) {
        return NEEDS_PAIRING.into();
    }
    let hint = if paired { format!(". {PAIRED}") } else { String::new() };
    format!("{what} (status {}, error {error}){hint}", status.0)
}

fn write(link: &Link, data: &[u8]) -> std::result::Result<(), String> {
    let most = link.session.MaxPduSize().unwrap_or(23).max(23) as usize - 3;
    for piece in data.chunks(most) {
        let buffer = DataWriter::new()
            .and_then(|w| {
                w.WriteBytes(piece)?;
                w.DetachBuffer()
            })
            .map_err(text("The device cannot be written"))?;
        let status = link
            .data
            .WriteValueWithResultAndOptionAsync(&buffer, GattWriteOption::WriteWithoutResponse)
            .and_then(|a| a.get())
            .and_then(|r| r.Status())
            .map_err(text("The device cannot be written"))?;
        if status != GattCommunicationStatus::Success {
            return Err(format!("The device cannot be written (status {})", status.0));
        }
    }
    Ok(())
}
