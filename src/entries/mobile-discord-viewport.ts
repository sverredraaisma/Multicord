import { widenViewport } from "../mobile/discordView";

// Native code's document-start script in Discord's main world while "Desktop site" is on (mobile/android, DiscordView.kt):
// the desktop layout gets a width it fits in.
widenViewport(document, window);
