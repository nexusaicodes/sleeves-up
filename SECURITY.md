# Security policy

## Reporting a vulnerability

Report security problems privately, through GitHub's
[private vulnerability reporting](https://github.com/nexusaicodes/sleeves-up/security/advisories/new),
never as a public issue. Include the app version (Settings → About), the platform and OS version,
and steps that reproduce it.

## Supported versions

Only the versions currently on Google Play and the App Store receive fixes, shipped as new releases.

## Scope

The free app makes no network call. Paid sync is the one network use: the record leaves the
device only sealed with AES-256-GCM under a key the server never sees, over HTTPS, to a private
sync server ([`docs/sync-api.md`](docs/sync-api.md)). Reports that matter most let someone:

- check in or out without passing the presence check (face detection or device unlock);
- read or change the record through an exported component, intent, notification action, widget,
  tile or control;
- read the record from the server or in transit, or open another account's data;
- make the free app, or sync before the user finishes setting it up, reach the network.

Out of scope: rooted, jailbroken or already-compromised devices, and the behaviour of Android, iOS,
the stores or the camera hardware.
