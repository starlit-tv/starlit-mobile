# Episode release calendar

Open **Library** and select the calendar icon. The Month view marks days with
known episode releases; select a date to see its episodes. Agenda shows dates
with releases from the past seven days through the next 120 days. The calendar
also offers the previous month for browsing and a Today shortcut.

The schedule uses the active profile's selected library and recent watch
progress, including saved anime represented as series. It prioritizes series
watched in the last 90 days, then recently saved series, with a limit of 150
distinct shows per refresh. Paused and dropped Simkl series are excluded,
as are restricted titles when the profile's kids filter is enabled.

Episode dates come from the app's existing metadata sources. Dates without a
valid calendar day are not listed. Date-only values stay on their stated day;
timestamps with a timezone are shown on the device's local day. Dates can
change at the source. A listed release does not guarantee a playable stream.
Select an episode to open its show's details with the corresponding episode
card and season selected; the horizontal episode carousel also positions
itself at that episode.
Refresh to retry missing metadata, and keep browsing results already loaded
if some sources fail.

The calendar does not introduce a service, new account, stored viewing
schedule, tracking event or notification permission. Existing episode release
notifications remain configured separately.

The month grid, date formatting and calendar approach are adapted from
[NuvioMobile PR #2889](https://github.com/NuvioMedia/NuvioMobile/pull/2889)
under GPL-3.0, using Starlit's existing metadata and profile architecture.
