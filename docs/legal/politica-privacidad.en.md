# Privacy policy

*Last updated: 2026-12-04 · Applies to Sky Hours (all versions).*

Courtesy translation. The Spanish version of this policy is the one that applies.

Sky Hours is a live wallpaper for Android that draws ten skies and blends them with the hour of the day. It is free, open source software and it works entirely on your device.

## What the app does with your data

| Data | Why | Where it goes |
| --- | --- | --- |
| Approximate location (optional) | Only if you tap "Use my location" in the *Real sun* schedule: work out when the sun rises and sets where you are, so the skies follow the real day | When you tap the button, Android asks you for the approximate location permission if you have not given it yet; precise location and background location are never requested. Your position is read once, at that moment and with the app open: it is the one the system gives or, if it cannot give one straight away, the last one it knows from the past hour. If you leave the app before it arrives, the reading is cancelled. Only the latitude and longitude are stored, in the app's private storage on your device, together with the label "My location" (not an address). The wallpaper then uses those stored coordinates to work out sunrise and sunset again each day, without reading your location again. **It never leaves your device.** |
| Automatic place (no permission needed) | Let the skies follow the real sun from the start, without asking for your location | The first time you open the app, and as long as you have not chosen a schedule, a mode or a place yourself, the app takes from its built-in city database the most populated city in your system's time zone (for example, Madrid for Europe/Madrid). It stores the city's name with the country, its latitude and longitude, the time zone identifier and a mark saying it is automatic, in the app's private storage, and changes it if you change time zone. If your time zone has no city in the database, it stores none (and deletes the one it had). It does not read your location or contact any service. As soon as you choose a schedule, a mode or a place, or tap "Forget location", the app stops picking and changing the city for you. If you only choose a schedule or a mode, the city already stored stays until you pick another place or tap "Forget location". It never leaves your device. |
| City you pick in the search | The alternative to your location: work out sunrise and sunset in that city | The search runs on your device, in a city database included in the app (from [GeoNames](https://www.geonames.org), licensed under CC BY 4.0); no service is contacted. The city's latitude and longitude and its name with the country are stored in the app's private storage. It never leaves your device. |
| Settings | Remember how you want the wallpaper: automatic mode or a fixed sky, the chosen schedule, any times you change by hand, sun and moon, stars, smooth gradient, fade on unlock, system colours, lock screen and the sky of its still image, whether you have already seen the welcome screen and whether you have already chosen a schedule, a mode or a place yourself | Stored in the app's private storage on your device (no other app can read them). Never sent. |
| Clock, date and time zone | Know which sky to show at each moment | Read from the system and used in memory. The time zone is only stored for the automatic place (row above). |
| Wallpaper | Show the sky on the home screen, the lock screen or both, animated or as a still image | The animated wallpaper is drawn on your device. If you choose a still image (for the home screen, the lock screen or both), the app hands it to Android, which stores and manages it like any other wallpaper. The image only contains the drawn sky. |

To delete the stored place, tap "Forget location" on the *Real sun* screen: it deletes the coordinates, the place name, the "My location" label and, if the place was automatic, its time zone and mark, and the wallpaper goes back to the original schedule. You can also clear the app's data in Android's settings; uninstalling the app deletes everything it stores. Picking another city replaces the previous coordinates. Removing the location permission stops new readings, but it does not delete a place that was already stored.

The approximate position is worked out by Android's location service with your device's settings. If that service uses Wi-Fi or mobile networks to work it out (for example, Google Location Accuracy), the system does so under its own terms; the app does not pass it any of your data.

## What the app does not do

- It has no accounts, no ads, no analytics, no trackers, no crash reporting and no third-party libraries that collect data.
- It does not declare the Android `INTERNET` permission, so the app has no network access. The only permissions it asks for are setting the wallpaper and, if you tap "Use my location", approximate location.
- It does not use or monitor your location in the background: it reads it only when you tap the button.
- On Android, the app asks Android to exclude its data (the settings and the stored place) from cloud backups and from transfers to a new device. If you change phones or reinstall the app, you will need to pick your place again.
- It does not share data with anyone.

## Links

*Settings › About* has links to this privacy policy, to the app's source code on GitHub, to its GPL-3.0 licence, to the GeoNames website and to the Creative Commons licence of its data. Tapping them opens the link in another app on your device, normally your browser, and from then on that website's own terms apply. "Send feedback" opens your email app with our address and a subject with the app's name and version already filled in (you can change it); the message only goes out if you send it from there. Nothing is sent by the app itself.

## The website

The website [skyhours.mainshai.com](https://skyhours.mainshai.com/), where this policy is published, uses no analytics and no cookies. It is served by Cloudflare.

## If you email us

The app sends nothing. The data controller is Daniel Mont Ferrandiz (DanielMF), Spain. If you write to [skyhours@mainshai.com](mailto:skyhours@mainshai.com), we use your email address, your name if you give it and what you tell us (including anything you attach) to answer you and deal with your question. If you exercise a data protection right, we process your request to meet our obligations under the GDPR (Art. 6(1)(c)). If we need to keep a conversation for a legal claim, we do so for as long as necessary for our legitimate interest in establishing, exercising or defending that claim (Art. 6(1)(f)). These providers take part along the way:

- **Cloudflare** (Cloudflare, Inc., United States) receives your message at our domain and forwards it straight away to our mailbox. It does not keep the messages once they are delivered, but it does keep a technical log of each forwarded message (sender, recipient, subject, date, authentication checks and delivery result). We can look at that log for 30 days; Cloudflare does not publish how long it keeps it or whether it can be deleted sooner. If you ask us to delete your data, we will also pass the request on to Cloudflare and tell you the result. Cloudflare also processes the email in the United States.
- **Google** (Gmail; Google Ireland Limited) is the mailbox where we read your message, store our replies and keep the conversation. A Gmail filter sends a copy of the messages we receive to Proton. Google may also process this data in the United States.
- **Proton** (Proton AG, Switzerland) keeps that copy of the messages we receive, as a backup. We do not reply from it.
- **Resend** (Plus Five Five, Inc., United States) sends our replies: we write them in the mail program on our computer and they go out through its sending server. According to its documentation, it keeps the content of each reply and its delivery log in the United States for 30 days and then deletes them; they cannot be deleted sooner except by asking Resend. If you ask us to delete your data, we will ask Resend too and tell you the result.

We do not add invisible images to our replies, or links that record whether you open them or tap them: Resend's open and click tracking is turned off.

For ordinary enquiries, we rely on our legitimate interest in replying. We do not add your address to a mailing list. We keep the conversation in Gmail (and in the mail program on our computer, which syncs with Gmail) and the copy in Proton for at most one year from the last message of the conversation, unless we need to keep them longer to deal with a complaint or claim. We run a clean-up every three months, and each time we delete whatever would reach one year before the next one. If we stop using any of those services, we delete whatever is in it. If you ask us to delete your messages sooner and the right to erasure applies, we delete them from all of them. If we need to keep any data, we will explain what we keep and why.

Cloudflare, Google and Resend may process data in the United States. Cloudflare, Inc. and Google LLC take part in the EU-US Data Privacy Framework (adequacy decision of the European Commission of 10 July 2023); Cloudflare's data processing agreement also includes standard contractual clauses. Resend's data processing agreement includes the European Commission's standard contractual clauses, and Resend states that it also takes part in the EU-US Data Privacy Framework. Proton is in Switzerland, which has an adequacy decision from the European Commission.

You can email skyhours@mainshai.com to access or correct your data, request erasure or restriction of processing, or object to processing based on our legitimate interests. You can also complain to the Spanish data protection authority (Agencia Española de Protección de Datos).

If you open an issue in the project's GitHub repository, what you write is public and GitHub's privacy policy applies.

## Children

The app does not collect personal data from anyone, including children. If you are under 14 and want to write to us, ask your mother, father or guardian to do it for you.

## Changes and contact

This policy is published at [skyhours.mainshai.com/privacy](https://skyhours.mainshai.com/privacy/). Changes will appear there and in the release notes. If you have questions, email [skyhours@mainshai.com](mailto:skyhours@mainshai.com).
