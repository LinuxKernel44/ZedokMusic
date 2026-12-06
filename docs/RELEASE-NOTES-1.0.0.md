# ZedokMusic 1.0.0 — release notes (draft, to finalize on release day)

Used as the GitHub release body. Final edits depend on the open items in `docs/RELEASE-1.0.md` (A5, A6, A7). Lines marked ⟦…⟧ are filled on release day.

---

## English

**ZedokMusic 1.0.0 — the first stable release.**

A digital audio workstation for Android: patterns and a playlist, piano roll, step sequencer, mixer with buses, sends and effect chains, automation, audio clips with a full audio editor, eight built-in instruments and effects with about 660 presets, and the ability to run real Windows plugins (VST3, VST2, CLAP) through Wine and Box64.

### Since the 0.x alphas
- Everything of the alphas is here, plus, in the last versions: MIDI learn, MIDI clock in, MIDI out (USB and Bluetooth), a mastering helper (measure the mix, set the master to −14 / −9 / −23 LUFS), tempo tap, Standard MIDI File and FL Studio exports, `.flp` import, project zip.
- Licensing: the Windows runtime no longer contains libmpeg2 (GPL) or FDK AAC; Windows software cannot decode MPEG-2 video or AAC through GStreamer (audio plugins do not need it).
- New in 1.0: an in-app **Help** (File → Help…), **demo projects** (File → Open demo…), safer saving (project files are written atomically and a project that fails to open is never overwritten), updates offer **stable releases only** by default (Settings → Updates).
- The full feature log is in `docs/CHANGELOG.md`.

### Updating
It installs over any earlier alpha (same signing key since 0.1.0); your projects and settings are kept. The first launch reinstalls the bundled Windows runtime (a few minutes; Windows plugins you installed are kept). Back up your ZedokMusic folder first if your work matters (File → Export project (zip) for one project).

### What has been tested
Galaxy S10, Android 12: install, update, first launch, playback, editing, export, Windows plugin hosting, the built-in plugins and their presets (listened to), 200+ automated tests (DSP against reference signals, project formats 1 to 15, MIDI, mastering, updater), a random-input stress run with no crash.

### What has NOT been verified
- The `.flp` export was opened in FL Studio 2026.2 on Windows (2026-12-06, four small test projects): it opens without any message, and the tempo, titles, channel and pattern names and colors, notes, playlist blocks, markers, a 7/8 time signature marker, a 960 PPQ project and a linked audio clip all appeared as written. Known limits: a project that starts in a time signature other than 4/4 (for example 3/4) shows 4/4 bars in FL Studio's playlist (a marker later in the song is honored); channels are empty Samplers (plugins are not exported); not checked yet: the audio clip's place in the playlist, playback of the clip, and re-saving the project in FL Studio. Only one FL Studio version was tried. The WAV + MIDI folder from "Export for FL Studio" remains the most complete way to move a project.
- MIDI learn, MIDI clock in/out and MIDI out over USB and Bluetooth have never been driven by real hardware.
- One device only (Galaxy S10, Android 12). Other phones, Android 13+, SD cards: untested.
- Windows plugins: only the ones tried. GPU-heavy plugins, online licences (iLok…) and Windows drivers may not work; each plugin host uses roughly 40% of a CPU core.
- The demo projects and the mastering helper's results have not been compared against other tools.

### Not in 1.0
A video track, MPE, a native Android CLAP host. See `docs/ROADMAP-FL-PARITY.md`.

### Reporting a bug
GitHub issues: https://github.com/LinuxKernel44/ZedokMusic/issues — say what you did, the phone and Android version, and attach the diagnostic text if the app offers it.

APK SHA-256 is in `SHA256SUMS`. Signing certificate SHA-256: `2bedf7a21d5c4ddada075bd5043e2894c137054b5a63ed36169db2484933aa13`.

---

## Français

**ZedokMusic 1.0.0 — la première version stable.**

Une station audio numérique pour Android : patterns et playlist, piano roll, séquenceur pas à pas, table de mixage avec bus, envois et chaînes d'effets, automation, clips audio avec éditeur audio complet, huit instruments et effets intégrés avec environ 660 préréglages, et la possibilité de faire tourner de vrais plugins Windows (VST3, VST2, CLAP) via Wine et Box64.

### Depuis les alphas 0.x
- Tout ce que contenaient les alphas, plus dans les dernières versions : MIDI learn, horloge MIDI en entrée, sortie MIDI (USB et Bluetooth), aide au mastering (mesurer le mix, régler le master à −14 / −9 / −23 LUFS), tap tempo, exports MIDI et FL Studio, import `.flp`, zip de projet.
- Licences : le runtime Windows ne contient plus libmpeg2 (GPL) ni FDK AAC ; les logiciels Windows ne peuvent plus décoder le MPEG-2 vidéo ni l'AAC via GStreamer (les plugins audio n'en ont pas besoin).
- Nouveautés de la 1.0 : une **aide** dans l'appli (File → Help…), des **projets de démonstration** (File → Open demo…), une sauvegarde plus sûre (fichiers projet écrits de façon atomique, un projet qui ne s'ouvre pas n'est jamais écrasé), et les mises à jour ne proposent par défaut que les **versions stables** (Settings → Updates).
- Le journal complet des fonctions est dans `docs/CHANGELOG.md`.

### Mise à jour
Elle s'installe par-dessus n'importe quelle alpha (même clé de signature depuis la 0.1.0) ; projets et réglages sont conservés. Au premier lancement, le runtime Windows intégré est réinstallé (quelques minutes ; les plugins Windows déjà installés sont conservés). Sauvegarde ton dossier ZedokMusic avant si ton travail compte (File → Export project (zip) pour un projet).

### Ce qui a été testé
Galaxy S10, Android 12 : installation, mise à jour, premier lancement, lecture, édition, export, hébergement de plugins Windows, plugins intégrés et leurs préréglages (écoutés), plus de 200 tests automatiques (DSP sur signaux de référence, formats de projet 1 à 15, MIDI, mastering, mise à jour), un test de stress en entrées aléatoires sans plantage.

### Ce qui n'a PAS été vérifié
- L'export `.flp` a été ouvert dans FL Studio 2026.2 sous Windows (2026-12-06, quatre petits projets de test) : il s'ouvre sans aucun message, et le tempo, les titres, les noms et couleurs des canaux et des patterns, les notes, les blocs de la playlist, les marqueurs, un marqueur de signature 7/8, un projet en 960 PPQ et un clip audio lié apparaissent comme écrits. Limites connues : un projet qui commence dans une signature autre que 4/4 (par exemple 3/4) affiche des mesures en 4/4 dans la playlist de FL Studio (un marqueur plus loin dans le morceau est respecté) ; les canaux sont des Samplers vides (les plugins ne sont pas exportés) ; pas encore vérifié : la place du clip audio dans la playlist, sa lecture, et le réenregistrement du projet dans FL Studio. Une seule version de FL Studio essayée. Le dossier WAV + MIDI de « Export for FL Studio » reste le moyen le plus complet de déplacer un projet.
- MIDI learn, horloge MIDI et sortie MIDI en USB et Bluetooth n'ont jamais été pilotés par du vrai matériel.
- Un seul appareil (Galaxy S10, Android 12). Autres téléphones, Android 13+, cartes SD : non testés.
- Plugins Windows : seulement ceux essayés. Les plugins qui exigent un GPU, une licence en ligne (iLok…) ou un pilote Windows peuvent ne pas fonctionner ; chaque hôte de plugin consomme environ 40 % d'un cœur.
- Les projets de démonstration et les résultats de l'aide au mastering n'ont pas été comparés à d'autres outils.

### Pas dans la 1.0
Piste vidéo, MPE, hôte CLAP natif Android. Voir `docs/ROADMAP-FL-PARITY.md`.

### Signaler un bug
Issues GitHub : https://github.com/LinuxKernel44/ZedokMusic/issues — dis ce que tu as fait, le téléphone et la version d'Android.

Le SHA-256 de l'APK est dans `SHA256SUMS`. SHA-256 du certificat de signature : `2bedf7a21d5c4ddada075bd5043e2894c137054b5a63ed36169db2484933aa13`.
