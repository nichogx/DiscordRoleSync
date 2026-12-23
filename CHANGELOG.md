# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [unreleased](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/unreleased) - unreleased

## [2.5.0](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.5.0) - 2026-12-23

### Added
- Online players are notified when their synced permission groups change; set `notifyOnRoleSync: false` to disable notifications
- Warning on startup, and when the bot joins a new Discord server, if the bot is in servers other than the configured one. Only one server is supported
- The bot token and MySQL password can be set with the `DRS_BOT_TOKEN` and `DRS_DB_PASSWORD` environment variables instead of `config.yml`

### Changed
- If the bot can't start after `/drs reload` or `/drs botrestart`, the plugin now stays enabled and keeps enforcing the whitelist, and the error is shown to whoever ran the command
- The bot no longer warns about a missing Manage Roles permission unless the linked role is enabled. It now also warns if Manage Nicknames is missing when nickname renaming is enabled, or if the linked role is above the bot's role
- The plugin now refuses to start with a clear error if a Discord command name in `commandNames` has uppercase letters or other characters Discord doesn't allow

### Fixed
- Config and translation migrations no longer fail to start on Minecraft 1.8.8
- `/drs reload` now applies all config.yml changes. It restarts the Discord bot when needed (for example to update slash commands), and warns which database settings only apply after a server restart
- Running `/drs botrestart` twice in quick succession no longer leaves two copies of the bot running
- The `admlink` command name and public replies settings in `config.yml` are no longer ignored. Existing configs are updated automatically
- Leaving, joining or changing roles in another Discord server the bot is in no longer removes players from the whitelist or changes their groups
- Slash commands can no longer be used from Discord servers other than the configured one. Before, admins of another server the bot is in could link, unlink and look up your players
- Players who leave or are banned from the Discord server while the bot is offline now lose their whitelist and groups when it starts again
- Role changes missed while the bot was disconnected from Discord are now applied when it reconnects
- Server startup no longer hangs when Modrinth is slow or unreachable. The update check now runs in the background and gives up after 10 seconds
- Removed a harmless "Automatically disabled CacheFlags" warning from the Discord bot on startup
- The plugin no longer tries to rename the Discord server owner, which Discord doesn't allow, and no longer logs a misleading "Bot has no permissions" warning for them
- Config upgrades now preserve custom Discord role to Minecraft group mappings and keep removed example groups out
- Reloading the server or the plugin no longer logs a `zip file closed` error

## [2.4.0](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.4.0) - 2026-11-02

### Added
- Official support for Minecraft versions up to 26.3
- The plugin now creates a `<tablePrefix>_schema_history` table to track database upgrades. Future versions will refuse to start on a database upgraded by a newer version
- Warning on startup when whitelist management is enabled but the vanilla whitelist is also on, which kicks players the plugin lets in. New servers on Minecraft 26.3+ have the vanilla whitelist on by default

### Changed
- **Breaking:** Java 17 or newer is now required. Servers running Java 8 or 11 must upgrade Java before updating the plugin
- Updated JDA (the Discord library) to 6.7.0, which supports Discord's channel obfuscation, mandatory from November 16, 2026
- Updated dependencies
- Smaller plugin JAR (about 4 MB less, now under 5 MB)
- Config validation now rejects a `database.tablePrefix` with characters other than letters, numbers and underscores, and a `language` with characters other than letters, numbers, underscores and dashes
- Housekeeping: CI and build improvements

### Fixed
- `/drs reload` now validates config.yml and keeps the previous config if it is invalid, instead of loading it and breaking linking and the whitelist
- The startup warning for a bot missing the Manage Roles permission now actually appears
- MySQL connections are no longer leaked when a database query fails, which could eventually exhaust the connection pool and stop linking from working
- Modrinth no longer lists Folia as a supported platform, as the plugin does not run on Folia
- Accented characters in built-in translations (e.g. Portuguese) no longer show up garbled on servers whose system encoding isn't UTF-8, such as many Windows servers
- Linked members who leave, are kicked or are banned from the Discord server are now removed from the whitelist even if the bot hadn't cached them yet
- Discord link and lookup commands no longer hang forever when the Mojang or GeyserMC API stops responding. They now give up after 10 seconds and show an error
- The plugin can now be safely reloaded with `/reload` or PlugMan. Previously, reloading left MySQL connections open and the SQLite database file locked

## [2.3.3](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.3.3) - 2025-07-09

### Added
- Official support for 1.21.6 and 1.21.7

### Changed
- Updated dependencies

## [2.3.2](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.3.2) - 2025-04-22

### Added
- Official support for 1.21.5

## [2.3.1](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.3.1) - 2025-04-21

### Changed
- Updated versions of many dependencies
- Better surface configuration errors when the plugin fails loading

### Fixed
- Information about the latest plugin version for update notifications is now pulled from a more reliable API

## [2.3.0](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.3.0) - 2024-12-27

### Added
- You can now add the permission `discordrolesync.bypasswhitelist` for a user to be whitelisted even when not linked, if the plugin's whitelist is enabled. Note that for most permissions plugins, to add a permission to the user they must first attempt to join.

## [2.2.4](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.2.4) - 2024-12-12

### Fixed
- Fixed a bug in which a user would get the linked role assigned before they were fully verified.

## [2.2.3](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.2.3) - 2024-12-09

### Fixed
- Fixed the message that's shown to a user when they're denied entry because they're not verified and the whitelist feature is enabled.

## [2.2.2](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.2.2) - 2024-10-25

### Changed
- Updated French translation

### Fixed
- Fixed issue where users would not get a group added if they already had a group that inherited from that group, when using LuckPerms.

## [2.2.1](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.2.1) - 2024-08-18

### Fixed
- Fixed a potential race condition when processing user groups that could cause groups to not be added correctly, or to be incorrectly removed. This also improves performance on large servers.

### Changed
- Improved the error shown to users when a Geyser user is not found in geysermc's cache.

As a reminder, Geyser support is still experimental.

## [2.2.0](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.2.0) - 2024-07-30

### Added
- You can now configure the bot to send command replies publicly in the channel, instead of privately (that only the sender can see). This is configurable per command.
- You can now specify a list of roles in which its members will not be renamed by this bot.
- You can now specify a template for renaming Discord users, supporting PlaceholderAPI and the player's Minecraft username.
- Added an option to configure how the plugin will choose to operate with online or offline UUIDs. Online and offline modes can now both be forced or manually set in each command, and there's a fallback mode that will use the offline UUID if the online UUID does not exist. This improves compatibility with login plugins in offline mode.

### Changed
- The placeholder `discord_nick` was broken, and has been replaced with `discord_display_name` which is now correct.
- Improved config file validation, with better and clearer error messages.

### Fixed
- Fixed compatibility with Java versions before Java 21 when using the PlaceholderAPI integration added in 2.1.0
- Fixed a bug with the Geyser/Floodgate integration that prevented Xbox usernames with spaces to be linked.

## [2.1.1](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.1.1) - 2024-07-07

### Fixed
- Fixed compatibility with older Paper versions (MC 1.16 and under) by removing a conflicting dependency.

## [2.1.0](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.1.0) - 2024-07-04

### Added
- [PlaceholderAPI](https://www.spigotmc.org/resources/placeholderapi.6245/) is now supported (optional). Placeholders can be put on the bot's Discord status. Placeholders with linked player count and player link information were also added. See plugin description for a list of placeholders supported. 

### Changed
- Default translations are no longer copied out of the .jar into the plugin folder. This means you will get updated translations when updating the plugin, instead of using whatever version existed when you first installed the plugin.
- The path for custom translations has been changed from `language` to `translations`.
- Updated Spanish translation

### Fixed
- The error message when a user is not found while linking is now shown properly to the user, as opposed to throwing a cryptic error on the console

## [2.0.0](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/2.0.0) - 2024-07-03

This is a large update! It's recommended to update as soon as possible, as it contains multiple security and bug fixes.
It also vastly improves the plugin's stability.

### Added
- A language file validator, which will update potentially old files existing on servers.
- Basic config file validation, versioning, and updating.
- Support for Discord slash commands
- **Experimental:** Added experimental support for Geyser/Bedrock users. Must be enabled in the config by setting up `experimental.geyser`.

### Changed
- Improved alerts for servers running old or unsupported versions. Messages are more descriptive, and differentiate between release and pre-release, development or test builds.
- The player count on the bot's activity is now updated every 3 minutes, instead of every 30 minutes.
- Embed colors now support custom hex colors, and different colors can be specified for info, error or success messages.
- Verification now needs to be done via a Discord `/verify` command, instead of sending the code to the bot's DM.
- Reduced plugin .jar size by removing unnecessary dependencies that are already bundled with Paper/Spigot.

### Removed
- Chat commands (the ones where you configure a prefix and send a message in a channel to get the bot to respond) have been removed. You should now use Discord slash commands.
  - Message reactions, response deletion, and other chat-related features and config options have also been removed, since there are no more chat commands.

### Fixed
- Fixes a potential memory leak when starting the server
- Improves thread-safety on a few features, including fixing a race condition when the bot is started and stopped in quick succession.
- Correctly cleans up async bot tasks when shutting down or restarting the Discord bot.
- Fixes a bstats metric that had been broken since the beta (linked users)
- Fixes a bug where the linked user's name would be "null" if they hadn't joined the server before linking.
- Fixed a bug where some features did not respect the `/drs reload` command

This update changes the major version because it breaks backwards-compatibility by removing chat commands. It is a drop-in replacement for server owners in every other way. 
Configs and language files will be automatically updated. Databases are fully compatible with 1.x.x.

## [1.3.1](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/1.3.1) - 2024-06-21

### Fixed
- **Important**: fixes a bug with getting Minecraft usernames that broke the -info command and the automatic Discord nickname rename feature. This was due to an API being removed by Mojang.

### Changed
- Username-related information now works for offline servers!
- Updated Japanese translation
- Small performance improvements and reduced .jar size
- Better messages for some server-side errors

## [1.3.0](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/1.3.0) - 2023-11-09

### Security
- Updated dependencies to fix security vulnerabilities
- Removed the runtime dependency downloader, so you no longer need to restart the server when first installing this plugin

### Fixed
- Fixed a bug with new Discord ID sizes (thanks @saul3740.2 on Discord for reporting!)

## [1.2.2](https://gitlab.com/nichogx/DiscordRoleSync/-/releases/1.2.2) - 2023-11-08

This is a no-op release due to the migration to GitLab for builds and tracking.

## [1.2.1](https://github.com/nichogx/DiscordRoleSync/releases/tag/1.2.1) - 2022-12-05

### Added

- A config option to use embeds instead of regular messages (disabled by default)
- Config options to change the Discord commands
- A config option to make the bot respond with messages instead of just reacting
- A config option to change the prefix of messages the bot sends on Minecraft

## [1.0.1](https://github.com/nichogx/DiscordRoleSync/releases/tag/1.0.1) - 2021-01-27

### Fixed

- Crash on startup with some SQLite versions

### Removed

- Support for all `1.0.0-BETA.x` versions. 

## [1.0.0](https://github.com/nichogx/DiscordRoleSync/releases/tag/1.0.0) - 2021-01-14

This plugin is now considered released (not in beta anymore), so updates should be less frequent now, and the number of new features added will be limited.

### Added

- German translation

### Fixed

- Bug with the config encoding that happened in a few select systems.

## [1.0.0-BETA.18](https://github.com/nichogx/DiscordRoleSync/releases/tag/1.0.0-BETA.18) - 2020-09-01

### Added

- `-admlink` command so staff can force link users.

## [1.0.0-BETA.17](https://github.com/nichogx/DiscordRoleSync/releases/tag/1.0.0-BETA.17) - 2020-08-26

### Fixed

- An exception that was thrown when users ran the link, unlink or info commands with no arguments.

## [1.0.0-BETA.16](https://github.com/nichogx/DiscordRoleSync/releases/tag/1.0.0-BETA.16) - 2020-08-26

### Fixed

- Conflict between whitelist and verification features. If the user already had the whitelist role before linking and verifying, they wouldn't be added to the whitelist until a server restart, or until the role was removed then added again.

## [1.0.0-BETA.15](https://github.com/nichogx/DiscordRoleSync/releases/tag/1.0.0-BETA.15) - 2020-08-19

### Added

- Option to disable SSL for MySQL connections

### Fixed

- Conflict between the message deletion and the verification features

## [1.0.0-BETA.14](https://github.com/nichogx/DiscordRoleSync/releases/tag/1.0.0-BETA.14) - 2020-08-19

### Added

- BungeeCord support
- Turkish translation

### Fixed

- Bug in MySQL connection
