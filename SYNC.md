# Syncing between devices

Reelhouse can keep these in step across your phone and TV:

- where you stopped in each movie and episode (Continue Watching)
- what you've finished watching
- My List
- which episode you were on in each series

It uses a free Cloud Firestore database in a Firebase project that you own. You set it up once. After that, each device just needs the same short sync code.

## 1. Create the Firebase project (about 5 minutes)

1. Go to <https://console.firebase.google.com> and click **Create a project**. Use any name, for example `reelhouse-sync`. You can turn Google Analytics off.
2. In the left menu, open **Build → Firestore Database** and click **Create database**.
   - Pick any location near you.
   - Choose **Start in production mode**.
3. Open the **Rules** tab, replace everything with the rules below, and click **Publish**:

   ```
   rules_version = '2';
   service cloud.firestore {
     match /databases/{database}/documents {
       match /syncGroups/{code} {
         allow get: if code.matches('RH-[2-9A-HJKMNP-Z]{4}-[2-9A-HJKMNP-Z]{4}');
         allow create, update: if code.matches('RH-[2-9A-HJKMNP-Z]{4}-[2-9A-HJKMNP-Z]{4}')
           && request.resource.data.keys().hasOnly(['state'])
           && request.resource.data.state is string
           && request.resource.data.state.size() < 900000;
       }
     }
   }
   ```

   These rules let the app read and write a sync document only when it knows that document's code. Nobody can list or delete the documents.
4. Click the gear icon → **Project settings**. Under **Your apps**, click the **Web** icon (`</>`), give it any nickname, and click **Register app**. You don't need Firebase Hosting. The config snippet it shows contains the two values you need:
   - `projectId`, e.g. `reelhouse-sync-1a2b3`
   - `apiKey`, e.g. `AIzaSy…`

   This API key only identifies the project. What protects your data is the rules above.

## 2. Add the values to GitHub

In this repository on GitHub, go to **Settings → Secrets and variables → Actions → Variables** tab, then click **New repository variable** twice:

| Name                  | Value              |
|-----------------------|--------------------|
| `FIREBASE_PROJECT_ID` | your `projectId`   |
| `FIREBASE_API_KEY`    | your `apiKey`      |

The next build (every push to `main`, or **Actions → Build APK → Run workflow**) has sync turned on. Install that APK on every device.

For local builds, put the same two values in `~/.gradle/gradle.properties` or export them as environment variables instead.

## 3. Connect your devices

Both devices must be signed in to the **same Xtream account**.

1. On one device, open **Settings → Sync across devices → Create sync code**. You get a code like `RH-7K2Q-9XMD`.
2. On every other device, open the same section, type that code, and choose **Join with this code**.

Nothing is lost when you join: what's already on the device is merged with what's synced.

## When it syncs

- when the app opens or comes back to the foreground, and every 2 minutes while it's on screen
- when you pause, finish, or leave a video (and every 2 minutes while one plays)
- when you add or remove something from My List
- whenever you press **Sync now**

If two devices change the same title, the more recent change wins. For example, if you finished an episode on the TV after the phone saved a resume point, it counts as watched on both.

## Privacy

Stream links are uploaded with your server address, username and password removed. Each device puts its own login back in. The sync document holds only titles, poster links, positions and timestamps. Anyone who knows your sync code could read or change it, so treat the code like a password. To start over with a new code, choose **Turn off sync** on each device, then create a new code.

The free Firestore tier (50,000 reads and 20,000 writes a day) is far more than a few devices use.
