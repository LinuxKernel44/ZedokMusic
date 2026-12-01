# ZedokMusic — Chantier « parité FL Studio »

Document de travail : tout ce qui manque par rapport à FL Studio, découpé en phases, avec l'ordre, les dépendances, les critères de réussite et les risques.
Mis à jour à chaque version. Case cochée = livré **et** vérifié (sur appareil ou hors ligne, précisé).

Règles de travail (inchangées) :
- Releases alpha locales sur GitHub (`LinuxKernel44/ZedokMusic`), SHA256SUMS vérifié par re-téléchargement, README mis à jour, `versionCode`/`versionName` incrémentés.
- Interface en anglais américain. Aucune icône ni code copié : tout est dessiné / écrit à la main (licences).
- Test sur le S10 avec l'APK debug (`adb install -r --user 0`). Ce qui n'est pas vérifié à l'oreille ou sur appareil est dit explicitement.
- Pas de `/code-review ultra` (coût hors abonnement).
- Compatibilité : un projet enregistré par une version plus ancienne doit toujours s'ouvrir (voir phase 0).

---

## Vue d'ensemble

| Phase | Thème | Taille | Dépend de |
|---|---|---|---|
| 0 | Fondations et bugs bloquants | S | – |
| 1 | Piano roll : vélocité et outils de notes | M | 0 |
| 2 | Patterns et Playlist | XL | 0 |
| 3 | Marqueurs, carte de tempo et de signature | L | 2 |
| 4 | Routage du mixer (sends, bus, groupes, sidechain), PDC, freeze | XL | 0 |
| 5 | Effets natifs de mixage et mesure | XL | 4 |
| 6 | Clips audio : fondus, courbes, time-stretch HQ, Edison, correction de hauteur | XL | 0 |
| 7 | Automation et modulation | L | 2, 3 |
| 8 | Formats de sons : SF2, SFZ complet, Decent Sampler, CLAP | L | 0 |
| 9 | Interopérabilité : MIDI, stems, FLP | XL | 2, 3, 4 |
| 10 | Finition et dette | M | tout |

Taille : S ≈ une version, M ≈ 2–4, L ≈ 5–8, XL ≈ 8+ versions.

Ordre recommandé : 0 → 1 → 2 → 3 → 4 → 5 → 6 → 7 → 8 → 9 → 10. Les phases 6 et 8 ne dépendent pas des patterns et peuvent s'intercaler si une phase lourde bloque.

---

## Phase 0 — Fondations et bugs bloquants

But : ne pas construire sur du sable. Tout ce qui suit change le modèle de données ou le moteur.

- [x] **0.1 Tempo réel passé aux plugins** (0.49.6, mesuré sur S10 avec un plugin VST2 sonde, voir `native/testfx/vst2test.cpp` ; chemin VST3 modifié mais non mesuré). Le README dit « fixé à 120 BPM » : tout plugin synchronisé au tempo (delay, LFO, arpégiateur VST) est faux. Passer le BPM du projet (et plus tard la carte de tempo) dans le `ProcessData` VST3/VST2 et aux processeurs natifs (`zdsp::Processor`). *Critère : un delay VST calé sur 1/4 tombe sur le temps à 90 et à 170 BPM (mesure hors ligne, rendu comparé à l'analyse des pics).*
- [~] **0.2 Signature et position musicale transmises aux plugins** (0.49.6 : position en quarts, début de mesure, lecture/arrêt, signature 4/4 fixe ; la signature variable attend la phase 3) (numérateur/dénominateur, position en quarts, début de mesure, état lecture/boucle). Prépare la phase 3.
- [x] **0.3 Versionnage du format de projet** (0.49.7 : `ProjectFormat.kt`, format 2, migrations ordonnées, fichier d'un format plus récent refusé et jamais écrasé, 7 tests + 4 projets témoins ; vérifié sur S10 : un projet v1 s'ouvre et se réenregistre en v2 avec sa sauvegarde, un projet « v99 » reste intact). Champ `format` dans le `.zedok`, migrations ordonnées, tests de chargement de projets d'anciennes versions (garder 3 fichiers témoins dans `app/src/test/resources`). Toute phase qui change le modèle ajoute une migration.
- [~] **0.4 Historique d'annulation unifié** (0.49.8 : `History.kt` + 8 tests ; notes, clips audio, mixer, tempo, gamme, renommage, automation ; vérifié sur S10 : mute, ajout de note, import / suppression de clip avec undo et redo en chaîne. Reste : ajout/suppression de pistes et d'effets, paramètres de plugin, presets.) (undo/redo global, pas seulement piano roll), avec une pile d'actions nommées. Nécessaire avant patterns/routage, qui multiplient les actions.
- [x] **0.5 Moteur : graphe de rendu explicite** (0.49.9 : pistes → bus → master avec ordre planifié et refus des boucles ; rendu des 7 scènes d'avant bit-exact, 2 scènes de bus ajoutées + 9 contrôles de routage ; pas encore d'effets sur les bus ni d'interface : phase 4). Aujourd'hui `mixTracks` somme les pistes. Introduire une structure « nœuds → connexions » (source, piste, bus, master) en C++ *sans changer le comportement*, avec tests hors ligne comparant le rendu avant/après (bit-exact). Prérequis des phases 4 et 5.
- [x] **0.6 Banc de tests hors ligne étendu** (fait : `native/dsptest/run_engine.sh`, moteur réel compilé sur PC avec un stub d'Oboe, 7 scènes d'or, mode `--strict` bit-exact, détection de non-déterminisme ; voir `docs/testing.md`) (`native/dsptest`) : rendu d'un projet de référence, sommes de contrôle, mesure de pics/RMS pour détecter les régressions audio sans oreille.

Risques : le graphe de rendu touche la boucle audio ; tout changement doit rester sans allocation ni verrou côté callback.

---

## Phase 1 — Piano roll : vélocité et outils de notes

But : gains visibles rapides, sans changer le modèle de projet (sauf champs de note supplémentaires, migration 0.3).

- [x] **1.1 Éditeur de vélocité** (0.50.0 ; vérifié sur S10 : glisser une tige, undo. Reste : pan/cutoff… voir 1.2, hauteur réglable) en bas du piano roll (barres par note, glisser pour modifier, tracé à main levée, sélection liée à celle des notes, redimensionnable). Les notes sélectionnées s'éditent ensemble.
- [x] **1.2 Propriétés par note** (0.51.0 ; format de projet 3, ZkEvent 16 octets / pont version 5 ; Hybrid, Sampler, Drums, Piano ; Grain non. Mesuré hors ligne sur Hybrid et Drums (pan, hauteur, coupure, release) ; Sampler et Piano non mesurés (échantillon / banque nécessaires) ; pas écouté) : pan, cutoff, résonance, accord fin (fine pitch), longueur de release. Les sélecteurs de contrôleur de l'éditeur du bas (vélocité, pan, cutoff…). Transmis aux instruments natifs via de nouveaux champs de `ZkEvent`.
- [x] **1.3 Ghost notes** (0.52.0, vérifié S10) : voir les notes des autres pistes (atténuées), option par piste.
- [x] **1.4 Quantize avancé** (0.52.0 : grille, début/fin, force, swing, fenêtre ; tests unitaires) : force (%), fenêtre, quantize des débuts / fins, swing, grille irrégulière.
- [x] **1.5 Humanize** (0.52.0) : décalage temporel, vélocité, longueur (aléatoire graduée, graine fixe pour reproductibilité).
- [x] **1.6 Strum / « aiguiser »** (0.52.0) : étaler un accord sur une durée, sens montant/descendant, courbe de tension.
- [x] **1.7 Arpégiateur d'édition** (0.52.0) (transformation, pas temps réel) : motifs, octaves, gate, swing ; applique sur la sélection.
- [x] **1.8 Chord stamps et détection d'accords** (0.52.0) : bibliothèque d'accords (selon la gamme du projet), tampon d'accord sur un tap, nom de l'accord affiché pour la sélection.
- [x] **1.9 Slide notes et portamento** (0.53.0 : Hybrid + Sampler ; le temps du portamento = paramètre Glide, au moins 70 ms ; mesuré hors ligne) : note « slide » qui glisse en hauteur vers la suivante ; paramètre de portamento par note ; support dans les instruments natifs (Hybrid, Piano exclus s'il n'y a pas de sens).
- [x] **1.10 Riff machine** (0.52.0) : générateur de motifs basé sur la gamme (rythme + hauteurs), régénérable, avec verrouillage de paramètres.
- [x] **1.11 LFO d'événements** (0.52.0) (modulation de vélocité/pan/cutoff sur une plage de notes) : outil de génération de courbes.
- [x] **1.12 Stamp/pinceau** (0.52.0 : pinceau de notes) : poser en continu des notes ou des motifs en glissant.

Critères : chaque outil a son test hors ligne (ou test unitaire Kotlin) sur l'entrée/sortie des notes ; les outils sont annulables.

Risques : beaucoup de petites interfaces tactiles ; garder une barre d'outils contextuelle claire, pas un menu géant.

---

## Phase 2 — Patterns et Playlist

But : le cœur du workflow FL. C'est le plus gros changement de modèle.

### Conception (à valider avant de coder)
- Un **pattern** = un ensemble de **canaux** (instrument + notes ou audio) avec une longueur ; les notes appartiennent au pattern, pas à la piste.
- La **Playlist** = pistes (lignes) contenant des **clips** : clip-pattern (référence à un pattern), clip audio, clip d'automation. Plusieurs clips peuvent référencer le même pattern (modifier le pattern modifie toutes les copies). Option « rendre unique » (clone indépendant).
- **Channel Rack** : liste des canaux (instruments natifs/VST + samples) avec volume, pan, mute/solo, routage vers une piste de mixer (voir phase 4), et **step sequencer** (grille 16/32/64 pas, vélocité par pas, tuple pour notes).
- Migration : chaque piste existante devient un canal ; ses notes forment un pattern « Pattern 1 » placé en clips ; le rendu doit rester **identique** (test bit-exact).

### Tâches
- [x] **2.1 Modèle de données** (0.54.0 ; format 4) (`DawModel.kt`) : `Pattern`, `Channel`, `PatternClip`, migration, sérialisation, tests de chargement d'anciens projets.
- [x] **2.2 Moteur** (0.54.0 : notes dérivées de la playlist, moteur inchangé) : lecture des notes d'un pattern à partir de la position des clips (compensation de longueur, boucle de pattern, pattern plus court/long que le clip), sans allocation dans le callback.
- [x] **2.3 Channel Rack + step sequencer** (0.55.0 : grille de pas, pads de Drums, peinture ; sans vélocité par pas ni tuplets) : grille de pas tactile, vélocité par pas, glisser pour peindre, copier/coller de pas, aperçu au toucher.
- [x] **2.4 Sélecteur de pattern** (0.54.0) (liste, renommer, couleur, dupliquer, supprimer, fusionner, diviser).
- [x] **2.5 Playlist** (0.54.0–0.55.0 : voie de patterns, mode Song / Pattern ; pas de pistes de clips audio mêlées aux patterns : les clips audio restent sur leurs pistes) : placement de clips-pattern par glisser, étirement (répétition ou coupe), clone, rendu unique, couleurs, mode **Song / Pattern** (lecture d'un pattern seul en boucle ou de la chanson entière).
- [x] **2.6 Piano roll sur un canal d'un pattern** (0.54.0) (le piano roll existant devient l'éditeur du canal courant du pattern courant).
- [x] **2.7 Clips de pattern liés** (0.54.0 : Make unique ; édition liée par construction) : indicateur visuel, « Make unique », « Select all instances ».
- [ ] **2.8 Navigateur** : patterns et canaux dans le sound browser.
- [x] **2.9 Performance** (0.55.0 : calcul pur de 40 canaux × 100 placements en < 2 s testé ; ouverture/lecture d'un gros projet non mesurées sur téléphone) : projets de 100 patterns / 40 canaux ; temps d'ouverture et de lecture mesurés.

Critères : un projet existant s'ouvre et sonne exactement pareil ; un beat 16 pas se fait en moins de 30 s ; modifier un pattern met à jour tous ses clips.

Risques : migration du format, régressions d'édition sur arrangement/piano roll, ergonomie sur petit écran (le Channel Rack doit rester utilisable au pouce).

---

## Phase 3 — Marqueurs, carte de tempo et de signature

- [x] **3.1 Marqueurs** (0.56.0) de la timeline : nom, couleur, saut de lecture, liste ; marqueurs de **tempo** et de **signature** (insertion à une mesure donnée).
- [x] **3.2 Carte de tempo** (0.56.0 : clips, notes, automation, boucle, curseur et plugins suivent la carte ; vérifié sur S10 : 100 → 150 BPM à la mesure 3) (BPM par segment, rampes de tempo) : le moteur convertit temps ↔ position en échantillons par la carte ; la lecture, l'enregistrement, l'export et l'étirement de clips audio (« Fit to project BPM ») l'utilisent.
- [~] **3.3 Signatures variables (0.56.0 : lignes de mesure et numéros de la règle de l'arrangement ; piano roll, rack et patterns comptent toujours des mesures de 4 temps ; métronome et « Fit to bar » non adaptés)** (4/4, 3/4, 7/8, 6/8 …) : règle, grille, début de mesure, métronome, « Fit to bar » selon la signature courante.
- [~] **3.4 Transmission aux plugins** (0.56.0 : tempo et position par segment ; signature toujours 4/4) (compléter 0.1/0.2 par segment).
- [x] **3.5 Interface** (0.56.0 : voie Markers · Tempo) : piste de tempo / de marqueurs en haut de la Playlist, édition tactile.

Critères : un projet à tempo variable s'exporte avec les bons points d'échantillon (mesure de position de pics hors ligne) ; changer la signature ne casse pas les clips existants.

Risques : tout ce qui suppose un BPM unique (étirement des clips, automation en battements) doit passer par la carte de tempo ; faire l'inventaire des usages avant de commencer (`grep` sur `bpm`/`ppb`).

---

## Phase 4 — Routage du mixer

Prérequis : 0.5 (graphe de rendu).

- [~] **4.1 Pistes de mixer indépendantes (0.57.0 : bus, sorties de piste ; pas les canaux du Rack vers n'importe quelle piste)** (canaux du Channel Rack → n'importe quelle piste du mixer), bus/groupes, master.
- [~] **4.2 Sends (0.57.0 : envois pré/post-fader, 4 par piste, niveau par envoi ; 0.59.0 : effets sur les bus ; pas de sidechain)** : niveau d'envoi par piste vers un bus (pré/post fader), plusieurs envois, bus d'effets partagés (reverb/delay).
- [x] **4.3 Groupes (0.57.0)** : sous-mix (la sortie d'une piste va vers un bus plutôt que le master) ; routage libre sans boucle (détection de cycle, message d'erreur).
- [ ] **4.4 Sidechain** : entrée latérale d'un effet (native et VST3 quand le plugin l'expose) ; sélection de la source dans l'interface de l'insert.
- [~] **4.5 Compensation de latence des plugins (PDC) (0.59.0 : chaque chemin vers le master est aligné sur le plus long, pistes, bus, envois ; calcul testé hors ligne ; la latence rapportée par les plugins eux-mêmes (VST3 getLatencySamples) n'est pas lue, pas d'option de désactivation ni d'affichage)** : lire la latence rapportée par chaque plugin (VST3 `getLatencySamples`, hôtes Wine), aligner toutes les voies sur la plus longue, avec option de désactivation ; affichage de la latence totale.
- [x] **4.6 Freeze / render de piste (0.58.0 ; rendu hors ligne testé ; interface non vérifiée sur le S10)** : rendre une piste (plugins compris) en audio, la remplacer par un clip audio gelé, dégeler pour retrouver les plugins ; cache dans `Cache/Freeze`.
- [~] **4.7 Interface (0.57.0 : bouton de sortie, dialogue d'envois, bandes de bus ; pas de glisser pour router ni de groupes repliables)** : vue mixer avec sélecteur de sortie/envois par piste, indicateurs de routage, glisser pour router, groupes repliables.
- [ ] **4.8 Stems** (préparation) : le graphe sait rendre une piste ou un bus seul.

Critères : tests hors ligne : somme de bus = somme des pistes ; PDC : deux voies avec un plugin de latence connue s'alignent à l'échantillon ; freeze produit un rendu identique à la lecture normale (à la tolérance près).

Risques : latence et CPU des hôtes Wine (≈40 % d'un cœur chacun) : plafonner le nombre d'hôtes, prévoir un avertissement.

---

## Phase 5 — Effets natifs de mixage et mesure

Tous natifs (`native/dsp/*`), enregistrés dans `registry.cpp`, avec presets et le même navigateur que les instruments.

- [ ] **5.1 EQ paramétrique** (8 bandes, types : cloche, étagères, passe-haut/bas, notch, pente 12–48 dB/oct, mode stéréo/M-S, analyse spectrale intégrée, glisser des nœuds au doigt).
- [ ] **5.2 Compresseur** (seuil, ratio, attaque, release, genou, makeup, sidechain interne et externe, mode peak/RMS, mélange parallèle, courbe de réduction de gain).
- [ ] **5.3 Limiteur** (lookahead, plafond, release automatique, indicateur de réduction).
- [ ] **5.4 Reverb** de qualité (algorithmique : FDN/Dattorro ; pré-délai, taille, amortissement, diffusion, mod).
- [ ] **5.5 Delay** (sync tempo via carte de tempo, ping-pong, feedback filtré, ducking).
- [ ] **5.6 Saturation / distorsion** (plusieurs courbes, oversampling 2×/4×, tone, mix).
- [ ] **5.7 Filtre** (LP/HP/BP/notch/peigne, pentes, enveloppe suiveuse, LFO sync).
- [ ] **5.8 Autres effets utiles** : chorus/flanger/phaser, tremolo, bitcrusher, transient shaper, gate, de-esser, widener (utilise déjà la roue stéréo), pitch shifter simple.
- [~] **5.9 Panneau de mesure (0.60.0 : loudness momentané / court terme / intégré / LRA, true-peak, corrélation de phase sur le master ; testé hors ligne et sur S10 ; 0.61.0 : analyseur de spectre 64 bandes sur le master ; pas encore : vectorscope, oscilloscope, mesure par piste)** (sur le master et par piste) : analyseur de spectre (FFT, lissage, échelle), **loudness** (momentané, court terme, intégré, LRA, true-peak, selon ITU-R BS.1770 / EBU R128), **vectorscope / corrélation de phase**, oscilloscope.
- [ ] **5.10 Intégration** : ces effets apparaissent dans la liste des inserts et des bus ; cohérence avec les presets natifs (étoile, aperçu).

Critères : chaque effet validé hors ligne (réponse en fréquence, courbe de compression, gain de réduction, true-peak) ; mesures LUFS comparées à un signal de référence (ex. sinus à -23 LUFS) ; aucune allocation dans le callback.

Risques : coût CPU des effets sur appareils anciens (mesurer avec `xruns`) ; oversampling optionnel.

---

## Phase 6 — Clips audio

### 6A. Éditions de base
- [x] **6.1 (0.62.0, réglage par curseurs dans l'éditeur de clip, pas de poignées à la main) Fondus d'entrée/sortie** sur chaque clip (poignées sur le clip), formes (linéaire, exponentielle, S, constante en puissance).
- [x] **6.2 (0.62.0, equal power, interrupteur global) Crossfades automatiques** entre clips qui se chevauchent sur la même piste.
- [x] **6.3 (0.64.0, points et segments linéaires, pas de courbes) Courbe de gain du clip** (enveloppe de volume dessinée sur le clip, points et segments, annulable).
- [x] **6.4 (0.64.0 : découpage à la tête de lecture, à la grille et aux marqueurs ; 0.65.0 : tranchage par transitoires) Découpage** (couper à la position, couper en grille, couper aux marqueurs) et **tranchage** par détection de transitoires (voir 6.7).

### 6B. Time-stretch de haute qualité
- [x] **6.5 (0.63.0 : SoundTouch, choix de l'utilisateur, LGPL en bibliothèque partagée) Moteur de stretch** meilleur que le WSOLA actuel. **Élastique est propriétaire (licence commerciale)** : ne pas l'utiliser. Options : **Rubber Band** (GPL ou licence commerciale ; le GPL imposerait la même licence au binaire), **SoundTouch** (LGPL), ou implémentation maison (phase vocoder avec préservation des transitoires + verrouillage de phase). *À décider avec toi avant de coder : voir Questions ouvertes.*
- [~] **6.6 (0.63.0 : 4 profils SoundTouch ; pas encore de préservation des formants ni de choix automatique) Modes** : rythmique (transitoires préservés), tonal/polyphonique, voix, formant préservé ou non ; prévisualisation, rendu mis en cache comme aujourd'hui.

### 6C. Edison-lite (éditeur audio complet)
- [~] **6.7 (0.66.0 : forme d'onde, zoom, sélection, lecture, copier / couper / coller / supprimer / rogner, silence, inverser, normaliser, gain, DC offset, fondus ; pas encore : enregistrement dans l'éditeur, pitch / étirement dedans, éditeur plein écran pour les clips Sampler) Éditeur audio** plein écran : forme d'onde, sélection, zoom, lecture, copier/couper/coller/supprimer, silence, inverser, normaliser, fondus, gain, DC offset.
- [x] **6.8 (0.68.0, dans l'éditeur audio) Vue spectrale** (spectrogramme), sélection fréquentielle.
- [x] **6.9 (0.68.0 : profil de bruit + soustraction spectrale lissée, de-click, passe-haut 24 dB/oct ; pas de gate spectral séparé) Nettoyage du bruit** (profil de bruit + soustraction spectrale, gate spectral), **de-click**, passe-haut anti-ronflement.
- [x] **6.10 (0.65.0 : détection + découpe en clips + envoi vers un nouveau Sampler ; pas d'export des tranches comme fichiers séparés) Détection de transitoires et tranchage** en régions, export des tranches vers le Sampler (slices sur les touches) ou en clips.
- [ ] **6.11 Enregistrement dans l'éditeur**, boucle, marqueurs et points de boucle.

### 6D. Correction de hauteur (type Newtone)
- [x] **6.12 (0.67.0, YIN en C++) Analyse mono** (YIN/pYIN) en notes ; affichage type piano roll.
- [~] **6.13 (0.67.0 : déplacer une note, correction vers la gamme avec force, vitesse de retune, aplatir le vibrato ; pas encore : décaler / couper / lisser une note, vibrato ajouté, formant réglable, courbe de hauteur dessinée) Édition** : déplacer chaque note détectée en hauteur, décaler, couper, lisser la transition, vibrato, formant ; **correction automatique vers la gamme du projet**, force, vitesse de retune.
- [x] **6.14 (0.67.0, TD-PSOLA : formants conservés par construction ; sans cache dédié) Rendu** (pitch-shift par segment avec préservation du formant, cache).

Critères : mesures hors ligne (durée, hauteur détectée avant/après, absence de clics aux jonctions) ; fondus sans discontinuité ; édition non destructive (les originaux restent dans `Samples/`, les rendus dans `Cache`).

Risques : qualité du stretch/pitch (subjectif, vérifier à l'oreille côté utilisateur) ; mémoire pour les spectrogrammes de gros fichiers (calcul par blocs et mise en cache).

---

## Phase 7 — Automation et modulation

- [~] **7.1 (0.73.0 : clips liés dans une voie « automation » de la playlist, création depuis une voie dessinée, éditeur plein écran, répétition, rendre unique ; vérifié sur S10 en 0.73.1 : création depuis une voie, voie AUTOMATION, éditeur, glisser un point, dupliquer, rechargement après redémarrage ; pas encore essayés : annulation, rendre unique, durée des emplacements, écoute ; pas encore : création d'un clip vide depuis la playlist, clips sur le volume / pan / largeur des pistes, plusieurs clips sur des lignes superposées) Clips d'automation** : un clip d'automation placé dans la Playlist, réutilisable (liés comme les patterns), s'applique à n'importe quel paramètre (VST, natif, volume, pan, largeur…).
- [x] **7.2 (0.74.0 : 7 formes dont ligne / palier / lissé / départ lent / départ rapide / sinus / double, tension réglable, magnétisme à la grille ; pas de modes « rampes » séparées ni de segments dessinés à la main) Courbes avancées** : tension réglable, hold, double-courbe, sinus, rampes, magnétisme à la grille ; conversion line/step/smooth existante.
- [x] **7.3 (0.72.0 : source = un paramètre d'une piste, plage d'entrée et de sortie, inversion, courbe ; pas de lien vers un contrôleur interne en tant que source nommée, ni vers le master / les bus) Liens entre contrôles** (« Link to controller ») : un contrôle pilote un autre avec plage, inversion, courbe.
- [x] **7.4 (0.69.0 : LFO synchronisé au tempo ; 0.71.0 : Peak controller ; 0.76.0 : Formula ; 0.78.0 : Envelope controller) Contrôleurs internes** :
  - **LFO / Formula** : expressions (sin, rampes, aléa), sync tempo, plage ;
  - **Envelope controller** : suit un déclencheur (note, début de clip) ;
  - **Peak controller** : suit le niveau d'une piste (ducking/sidechain « à l'ancienne »).
- [x] **7.5 (0.75.0 : enregistrement dans la voie, dans le clip d'automation sous la tête de lecture, refus sur un paramètre piloté par un contrôleur ; pas d'enregistrement des mouvements d'un contrôleur lui-même) Enregistrement d'automation** depuis le mouvement des potars en lecture (REC existe : étendre aux clips et aux contrôleurs).
- [ ] **7.6 Interface** : liste des contrôleurs liés, indicateurs sur les potars, édition tactile.

Critères : l'automation suit la carte de tempo (en battements) ; test hors ligne : un LFO de 1/4 à 120 BPM = 2 Hz.

Risques : cohérence avec l'automation existante par paramètre (migration 0.3) ; le coût CPU de nombreux contrôleurs.

---

## Phase 8 — Formats de sons

- [~] **8.1 (0.79.0 : lecteur SF2 maison dans Zedok Bank, sans modulateurs, LFO ni enveloppe de modulation ; pas essayé sur une vraie banque) SoundFont 2 (.sf2)** : lecture complète (zones, générateurs, modulateurs, boucles, sample-rate) par un moteur natif ; base candidate : **TinySoundFont** (MIT) ou implémentation maison.
- [~] **8.2 (0.77.0 : lecteur SFZ + instrument Zedok Bank ; pas encore : filtres hors passe-bas, enveloppes de filtre, LFO, key-switches sw_*, CC, FLAC / OGG, streaming) SFZ complet** : étendre l'import actuel (régions, groupes, `lokey/hikey/lovel/hivel`, `loop_*`, `ampeg_*`, `fil_*`, `cutoff`, `lfo`, `trigger`, `group/off_by`, `sw_*` key-switches, `seq_*` round-robin, `#include`/`#define`, opcodes de modulation courants). Test sur des banques libres.
- [~] **8.3 (0.80.0 : groupes, échantillons, boucles, enveloppe, tags ; pas : interface, effets, modulateurs, archives .dslibrary ; pas essayé sur une vraie banque) Decent Sampler** (`.dspreset`, XML ouvert) : groupes, samples, boucles, enveloppes, effets simples, UI de potars ; c'est un format documenté et libre, donc faisable.
- [ ] **8.4 Banques Kontakt (.nki/.nkx/.nkc)** : **non faisable** en l'état (format propriétaire, souvent chiffré ; usage hors Kontakt non autorisé). Proposition : lire uniquement les **samples WAV non chiffrés** d'une banque (si l'utilisateur les a) et fournir un assistant de cartographie manuelle vers le Sampler. À confirmer.
- [~] **8.5 (0.81.0 : hôte CLAP Windows via Wine : sonde, paramètres, notes, transport, éditeur, état des paramètres ; pas : hôte CLAP natif Android, extension state, plusieurs plugins par fichier, sidechain ; vérifié sur S10 avec un plugin de test en 0.81.1 ; pas essayé avec un vrai plugin) CLAP** : hôte CLAP **natif Android** (plugins `.clap` compilés pour ARM64 Android ; peu nombreux aujourd'hui) **et** hôte CLAP Windows via Wine + Box64 comme pour VST3 (même architecture mémoire partagée). Spécification MIT : légal. Étapes : lecture de l'entrée `clap_entry`, paramètres, notes/événements, GUI, état, thread-check.
- [ ] **8.6 Navigateur** : formats reconnus dans la bibliothèque, présets de banques, aperçu.

Critères : une banque SFZ/SF2/Decent chargée dans le Sampler joue au bon hauteur/vélocité/boucle (mesures hors ligne) ; un plugin CLAP de test charge, expose ses paramètres, et rend de l'audio.

Risques : la diversité des opcodes SFZ (couvrir les 90 % courants, lister clairement ce qui est ignoré) ; CLAP natif Android rare ; temps de chargement de grosses banques (streaming comme pour le piano).

---

## Phase 9 — Interopérabilité

Objectif de l'utilisateur : « pouvoir continuer sur FL Studio Windows ».

- [x] **9.1 Export MIDI** (`.mid`) : un fichier multi-pistes (une piste par canal/pattern ou arrangé), tempo et signature de la carte, noms de pistes, marqueurs.
- [x] **9.2 Import MIDI** : tempo, signatures, pistes → canaux/patterns, quantification optionnelle.
- [x] **9.3 Export de stems** : une piste/bus par fichier (WAV/FLAC), mêmes réglages d'export que l'audio actuel, plage entière ou boucle, avec ou sans effets de master, nommage `Projet - Piste.wav`.
- [x] **9.4 Export multi-pistes pour FL** : dossier `Projet_FL/` avec stems + MIDI + `README.txt` (tempo, signature, instruments d'origine) : **solution robuste et immédiate** pour continuer sous FL.
- [~] **9.5 Export FLP (projet FL Studio)** (palier 1 lecture : fait, 0.87.0, vérifié sur un vrai projet FL 20.8.4 ; palier 2 écriture : fait, 0.86.0, relu par PyFLP, **non vérifié dans FL Studio** ; palier 3 plugins : non garanti) : le format est propriétaire et non documenté officiellement ; il existe des analyses publiques (rétro-ingénierie) mais **sans garantie** et il évolue à chaque version. Plan réaliste en paliers :
  - palier 1 : lire des FLP simples (tempo, patterns, notes, noms de canaux, mixer de base) pour l'import ;
  - palier 2 : écrire un FLP **minimal** (tempo, patterns avec notes, playlist, noms) ouvrable dans une version donnée de FL ;
  - palier 3 : plugins/paramètres : **non garanti** (état binaire des plugins).
  Tout est testé par l'utilisateur sur FL Studio Windows (je n'y ai pas accès) : on avance palier par palier avec ses retours.
- [x] **9.6 Export/import par dossier de projet** (zip du projet : `.zedok` + `Samples/` + `Presets/`) pour transfert PC/téléphone, avec chemins relatifs.
- [x] **9.7 Dither et normalisation à l'export** (TPDF, noise-shaped), arrondi propre en 16 bits.

Critères : MIDI exporté ouvert dans un lecteur indépendant, mêmes notes et mêmes positions (comparaison automatique par script) ; stems resomme exactement au rendu master (tolérance de 1 LSB) ; FLP : réussite si FL le charge sans erreur (vérifié par l'utilisateur).

Risques : FLP (légal : rétro-ingénierie d'interopérabilité, ne pas copier de code ou de ressources FL) ; changements de version de FL ; plugins non transférables.

---

## Phase 10 — Finition et dette

- [ ] **10.1 Performances** : profilage (CPU moteur, mémoire, temps de chargement), seuils par appareil.
- [x] **10.2 Documentation** (1.0 en préparation) : README réécrit (résumé) + `docs/CHANGELOG.md` (journal détaillé), aide dans l'application (File → Help, 12 sujets), deux projets de démonstration (File → Open demo). Non relus à l'oreille/par l'utilisateur.
- [ ] **10.3 Raccourcis clavier configurables** (clavier physique/BT), curseurs de défilement.
- [ ] **10.4 Accessibilité et ergonomie** : tailles tactiles, retours haptiques, thèmes.
- [x] **10.5 Tests** (commande unique `tools/test-all.sh` ; les « projets témoins » restent à étoffer) : suite hors ligne exécutable d'une commande, scénarios de non-régression audio, projets témoins.
- [x] **10.6 Autres idées FL** (selon retours) : faits : tempo tap, MIDI learn (CC), MIDI out (USB, Bluetooth), sync d'horloge en entrée, aide au mastering. **Abandonnés pour l'instant (décision du 2026-12-01) : piste vidéo, MPE.** MIDI jamais piloté par du vrai matériel.

---

## Questions ouvertes (à trancher quand on arrivera à la phase concernée)

1. **Time-stretch HQ** (6.5) : Rubber Band en GPL (le binaire du projet devient GPL, donc le code doit rester ouvert), SoundTouch en LGPL, ou un moteur maison ? Le dépôt a une licence MIT/autre ? À confirmer avant de choisir.
2. **Kontakt** (8.4) : accepter l'option « samples WAV + cartographie manuelle » ?
3. **FLP** (9.5) : lecture seule d'abord, ou écriture directement ? Quelle version de FL Studio utilises-tu (pour tester) ?
4. **Channel Rack** (2.3) : disposition portrait/paysage ; préférence pour un panneau latéral ou une vue plein écran ?
5. **Limites CPU** : plafond d'hôtes Wine simultanés à imposer (4 ?) pour garder la lecture stable sur S10.

## Journal d'avancement

| Version | Date | Contenu |
|---|---|---|
| 0.60.0-alpha | 2026-11-28 | Phase 5 (début) : mesure de loudness BS.1770 / R128 sur le master. Constat : EQ 6 bandes, compresseur, limiteur, reverb, delay, chorus / phaser / saturation / bitcrusher existaient déjà (5.1 à 5.7 en grande partie) |
| 0.61.0-alpha | 2026-11-28 | Phase 5 : analyseur de spectre du master (FFT 4096 Hann, 64 bandes log, pic retombant) dans le panneau de mesure ; testé hors ligne (t_spectrum) et sur S10. |
| 0.62.0-alpha | 2026-11-28 | Phase 6 (début) : fondus d'entrée/sortie par clip (4 formes) et crossfades automatiques sur les chevauchements ; format 7. Testé hors ligne (11 contrôles dans engine_golden, rendus de référence inchangés) ; le projet de test s'ouvre sur S10 ; l'éditeur de fondus n'a pas été essayé sur le téléphone (pas de clip audio dans le projet de test). Corrigé en cours de route : un ordre d'initialisation qui empêchait l'ouverture des projets. |
| 0.63.0-alpha | 2026-11-29 | Phase 6 : SoundTouch 2.3.3 remplace le WSOLA maison (bibliothèque partagée LGPL, notices mises à jour) ; profils Stretch / Rhythmic / Tonal / Voice. Testé hors ligne (24 contrôles sur sinus : longueur, hauteur, niveau, 4 profils) ; sur S10 : étirement ×0,5 en mode Rhythmic appliqué à un clip (0,60 s → 1,20 s), pas de plantage. Pas jugé à l'oreille. Le WSOLA reste en secours quand la bibliothèque native est absente (tests JVM). |
| 0.64.0-alpha | 2026-11-29 | Phase 6 : découpage des clips audio (tête de lecture / mesure / temps / marqueurs, annulable, clips partageant le même fichier) et enveloppe de volume par clip ; format 8. Testé hors ligne (6 contrôles : deux moitiés = clip entier à 1e-6 près, rognage, enveloppe) ; sur S10 : « Split every beat » donne 2 clips affichant chacun leur moitié de forme d'onde, l'éditeur d'enveloppe ajoute des points. Pas essayés sur le téléphone : annulation du découpage, sauvegarde / rechargement d'un clip découpé, lecture. Limite : hauteur / vitesse refusées sur un clip découpé. |
| 0.65.0-alpha | 2026-11-29 | Phase 6 : détection de transitoires (AudioFx.onsets : montée d'énergie, sensibilité réglable, recalage sur l'attaque), « Slice by transients… » (aperçu des coupes sur la forme d'onde, découpe en clips ou envoi vers un nouveau Sampler) ; le Sampler accepte des points de découpe personnalisés (état slicepts). Testé : 3 tests JVM sur signaux synthétiques (position à ±6 ms, silence / sinus sans coupe, sensibilité), test hors ligne du Sampler (3 touches = 3 tons) ; sur S10 : boucle de 4 coups → 3 coupes affichées aux bons endroits, « To Sampler » crée la piste avec le message « 4 slices ». Constaté aussi au passage : un clip découpé avec enveloppe se recharge correctement après redémarrage de l'appli. Pas écouté : lecture des tranches sur les touches du Sampler sur le téléphone, annulation du découpage. |
| 0.66.0-alpha | 2026-11-29 | Phase 6 : éditeur audio plein écran (AudioEdit : fonctions pures, 11 tests JVM ; AudioPreview pour l'écoute ; remplacement du clip en une étape d'annulation avec instantané complet du clip). Sur S10 : l'éditeur s'ouvre, la sélection par glissement et « Silence » marchent, « Normalize » puis « Apply » remplace le clip par un nouveau fichier « … edited (2).wav » avec la forme d'onde agrandie. Un défaut vu et corrigé : les boutons du haut passaient sous la barre d'état. Pas essayés : lecture (Play) au casque / haut-parleur, annulation de l'Apply dans le projet, copier / coller entre deux clips, rechargement après « Apply ». |
| 0.67.0-alpha | 2026-11-29 | Phase 6 : correction de hauteur monophonique. native/dsp/pitch.h (YIN + TD-PSOLA), PitchModel.kt (segmentation en notes, gamme du projet, courbe de rapport avec vitesse de retune et aplatissement du vibrato), éditeur « Pitch correction… ». Testé : 17 contrôles natifs (voyelle synthétique à ±2 cents, bruit et silence non voisés, pas d'erreur d'octave à 110 Hz, glissando, décalages de +2 / +5 / −3 / −7 demi-tons à moins de 1 % avec formants conservés à 4 dB près, marche de hauteur, stéréo) et 9 tests JVM du modèle. Sur S10 : mélodie de 4 notes désaccordées (60,36 / 62,60 / 64,35 / 60,40) → 4 notes détectées, « Correct all to C major » puis « Apply » : le fichier produit mesure 59,96 / 62,03 / 64,08 / 59,98, durée identique. Pas écouté (qualité sonore, artefacts), pas testé sur une vraie voix ni un instrument réel. Limites : une voix à la fois, pas d'accords. |
| 0.68.0-alpha | 2026-11-29 | Phase 6 : Spectral.kt (FFT, spectrogramme, masquage par bande, profil de bruit + soustraction spectrale, de-click, passe-haut) et leurs commandes dans l'éditeur audio. Testé : 8 tests JVM (FFT, bin du spectrogramme, bande retirée / conservée, bande limitée dans le temps, bruit −12 dB sans toucher la tonalité, réparation de 5 clics sans toucher un signal propre, passe-haut). Sur S10 : le spectrogramme s'affiche, une sélection rectangulaire s'affiche, « Learn noise » + « Denoise » + « Apply » sur un sinus bruité : bruit −15,0 dB (réglage 15 dB), tonalités −0,7 dB (1 kHz) et −1,4 dB (2,5 kHz, plus faible), durée identique. Pas écouté. Pas essayés sur téléphone : Band −12 dB / Band off, De-click, High-pass. |
| 0.69.0-alpha | 2026-11-29 | Phase 7 (début) : LFO d'automatisation synchronisé au tempo (native/dsp/lfo.h, AutoLane moteur avec carte de tempo copiée à chaque édition, setTempo republie le projet) ; éditeur « + LFO » dans la vue Auto ; format 9. Testé : 12 contrôles de lfo.h (1 cycle par temps à 120 BPM = 2 Hz, 4 cycles par temps à 90 BPM = 6 Hz, carte de tempo 120 puis 60, plages, formes, aléatoire uniforme) ; test moteur de bout en bout (Hybrid, Volume modulé par un LFO carré : 24 dB d'écart, alternance toutes les 0,25 s à 120 BPM et toutes les 0,5 s à 60 BPM) ; sur S10 : l'éditeur d'LFO s'affiche et se règle. Pas vérifié sur le téléphone : l'effet audible, la sauvegarde puis le rechargement d'une piste avec LFO (couverts seulement par le fichier témoin v9). Pas fait : clips d'automation (7.1), liens (7.3), courbes avancées (7.2), enregistrement (7.5). |
| 0.69.1-alpha | 2026-11-29 | Correction demandée : l'aperçu automatique du navigateur de presets ne joue plus sur une piste dont le plugin joue déjà des notes (lecture du morceau avec une note à la tête de lecture, ou touche tenue au clavier MIDI / à l'écran) ; une autre piste, y compris une autre instance du même plugin, n'empêche pas l'aperçu. Le test se refait avant chaque note de l'aperçu (un aperçu en cours s'arrête si la lecture ou une touche démarre). Vérifié : compilation, tests existants ; PAS vérifié à l'oreille ni sur le téléphone. |
| 0.70.0-alpha | 2026-11-29 | Demande : option « Snap live notes to the scale » dans la fenêtre de la gamme du projet (clavier MIDI et clavier à l'écran uniquement ; piano roll, rack et pads de batterie jamais décalés ; égalité → note du bas ; la relâche arrête la note réellement jouée ; format 10). Testé : 5 tests JVM de Theory.nearestInScale ; fichier témoin v10 ; sur S10 : l'interrupteur s'affiche et s'active, appuyer sur do#4 au clavier à l'écran allume do4 (do majeur). Pas essayé : clavier MIDI physique (même chemin de code), enregistrement des notes décalées, rechargement. |
| 0.70.1-alpha | 2026-11-29 | Demande : la zone de vélocité (et des autres propriétés de note) sous le piano roll est masquée par défaut ; le bouton « Vel » l'affiche. Vérifié : compilation et affichage sur S10. |
| 0.71.0-alpha | 2026-11-29 | Phase 7 : Peak controller (niveau d'une piste avant son fader, mesuré à chaque bloc, suiveur attaque / relâche par voie, plage min / max, inversion, sensibilité ; une voie de contrôleur dans AutoLane) ; éditeur « + Peak » ; format 11. Testé : test moteur de bout en bout (piste « kick » coupée qui fait baisser le Volume d'un Hybrid : 24 dB d'écart pendant / après, retour progressif avec le release ; version non inversée dans l'autre sens) ; fichier témoin v11 ; sur S10 : le choix de la source, du paramètre et l'éditeur s'affichent ; un LFO créé en 0.69 est bien rechargé après redémarrage. Pas écouté, pas essayé sur le téléphone : l'effet audible. Limite : la source est une piste (pas un bus ni le master), retard d'un bloc. |
| 0.71.1-alpha | 2026-11-29 | Demande : le piano roll descend jusqu'à C0 (les octaves C0 et C1 complètes ; plus bas qu'avant : C2). Vérifié : compilation, et sur S10 la dernière rangée en bas est C0 avec ses 12 notes. Pas vérifié : le rendu sonore des notes très graves selon le plugin. |
| 0.72.0-alpha | 2026-11-29 | Phase 7 : liens entre contrôles (voie de type « link » : source = paramètre d'une piste, lu dans le moteur à chaque bloc, soit via la voie d'automatisation de la source si elle en a une, soit via la valeur que le plugin a à cet instant ; entrée min / max, inversion, courbe x^gamma, sortie min / max) ; assistant « + Link » en trois étapes et éditeur avec dessin de la transfert ; format 12. Testé : test moteur de bout en bout (source pilotée par un LFO carré → la cible suit : 19 dB d'écart, inversé aussi ; source statique 0,15 contre 0,85 → 21 dB) ; fichier témoin v12 ; sur S10 : l'assistant (source, paramètre source, paramètre cible) et l'éditeur s'affichent, « Polyphony follows Zedok Sampler · Start » ; une voie de peak controller créée en 0.71 est bien rechargée après redémarrage. Pas écouté. Limites : un seul contrôleur par paramètre ; la source est identifiée par son numéro dans le plugin ; lien d'un seul sens (pas de boucle : une source qui est elle-même un lien est lue par la valeur du plugin). |
| 0.72.1-alpha | 2026-11-29 | Corrections issues d'une revue de code : (1) planLinks oubliait les effets de bus ; (2) le suiveur du peak controller restait figé quand le transport est arrêté (garde par position seule) : il compare maintenant aussi le compteur de blocs ; (3) un lien retrouve sa source par son nom au chargement ; (4) « + LFO » / « + Peak » sur un paramètre qui a déjà ce contrôleur le sélectionne ; (5) un contrôleur est refusé sur une voie d'automatisation dessinée. Non traité : la lecture de la valeur du plugin dans le moteur pour une source non automatisée (lecture directe d'un tableau partagé, sans verrou ; vérifiée par lecture du code, pas mesurée avec un plugin Windows) et les liens en chaîne (lus avec un bloc de retard). Vérifié : tests moteur identiques, tests unitaires, et sur S10 les trois voies (LFO, peak, lien) se rechargent après redémarrage. |
| 0.73.0-alpha | 2026-11-30 | Phase 7 : clips d'automation (AutoClipM / AutoPlaceM, AutoClipMath.compile : placements répétés, coupés, marche entre deux clips, chevauchement coupé au début du suivant ; opérations annulables par instantanés ; voie d'automatisation de la cible générée à partir des placements et non sauvegardée avec la piste ; voie « AUTOMATION » dans la playlist ; éditeur de courbe plein écran ; format 13). Testé : 8 tests JVM de la compilation (décalage, répétition, coupe, ordre, chevauchement, clip vide, temps strictement croissants, aller-retour depuis une voie) ; fichier témoin v13 ; les tests moteur des voies d'automatisation sont inchangés. NON vérifié sur téléphone (le S10 n'était plus connecté en fin de session) : tout l'écran, les gestes (toucher, glisser, appui long), la sauvegarde puis le rechargement, l'annulation. Le code ne s'exécute que si le projet contient un clip d'automation (sauf le tracé des voies existantes, refactoré en PointsEditor). |
| 0.73.1-alpha | 2026-11-30 | S10 reconnecté : vérification de la 0.73.0. Défaut trouvé : le chargement d'un projet avec clips d'automation échouait (les listes étaient déclarées après le bloc init : NullPointerException dans load()), donc les clips disparaissaient à la réouverture ; le fichier sauvegardé était correct. Corrigé en déplaçant les déclarations. Vérifié : création d'un clip depuis une voie dessinée, voie AUTOMATION dans la playlist, éditeur plein écran (ajout et glisser de points), menu d'appui long, duplication, rechargement après redémarrage (clip et courbe modifiée). L'ancien tracé des voies d'automatisation (refactoré) fonctionne toujours. Non essayés : annulation, rendre unique, durées 1 à 8 mesures, écoute de l'effet. |
| 0.74.0-alpha | 2026-11-30 | Phase 7 : courbes avancées (native/dsp/curve.h : 7 formes + tension, octet de forme = forme sur 3 bits + tension sur 5 bits, 0 = sans tension donc les projets et les octets d'avant sont lus comme avant ; copie Kotlin AutoCurve pour le dessin) ; barre de courbes partagée (voies et clips), bouton Snap. Testé : 40 contrôles de curve.h (bornes, monotonie, symétries, valeurs exactes, aller-retour de l'octet), 3 tests JVM, 5 contrôles moteur (départ lent plus bas / rapide plus haut / palier / tension / même valeur finale) ; la référence de la scène « automation » du moteur a changé de somme de contrôle (calcul en float au lieu de double) avec des niveaux identiques ; sur S10 : barre de 7 formes + Snap, tension +0,46 sur « Slow » dessinée en courbe, sauvegarde (forme 3, tension 0,458) et rechargement. Pas écouté. Limite : le magnétisme suit la grille des réglages, pas un pas propre à l'éditeur. |
| 0.75.0-alpha | 2026-11-30 | Phase 7 : enregistrement d'automation étendu (AutoClipMath.relativeBeat / record : position dans le clip avec répétition, écrasement de ce qui est juste devant la tête de lecture ; refus sur LFO / peak / lien avec un message une seule fois par prise). Testé : 3 tests JVM. Sur S10 : REC armé, lecture, tourner le bouton « A Level » du Hybrid crée la voie « A Level » avec ses points (la voie apparaît dans la vue Auto). Non essayé sur téléphone : l'enregistrement dans un clip d'automation (paramètre continu piloté par un clip) et le message sur un paramètre à contrôleur. Constaté, non modifié : le bouton Stop laisse REC armé. |
| 0.76.0-alpha | 2026-11-30 | Phase 7 : contrôleur Formula (native/dsp/formula.h : analyseur récursif sans allocation à l'évaluation, limites de longueur 400 / 200 nœuds / profondeur 40, noms insensibles à la casse, fonctions et ondes en cycles ; voie « formula » du moteur évaluée sur la position en temps donc suit la carte de tempo ; JNI checkFormula / evalFormula ; éditeur avec vérification en direct, aperçu de 16 temps, exemples ; format 14). Testé : 19 contrôles de l'analyseur (priorités, puissance associative à droite, modulo négatif, variables, ondes, aléatoire, clamp, erreurs, imbrication de 100 parenthèses refusée, compilé aussi sous ASan / UBSan), 3 contrôles moteur de bout en bout (onde carrée à 120 puis 60 BPM, rampe), fichier témoin v14 ; sur S10 : dialogue, messages d'erreur avec position, aperçu, création, éditeur de la voie, refus sur un paramètre qui a déjà un contrôleur, et voie rechargée après redémarrage. Pas écouté. Reste de 7.4 : Envelope controller (suit un déclencheur : note, début de clip). |
| 0.77.0-alpha | 2026-11-30 | Phase 8 (début) : instrument Zedok Bank (native/dsp/bank.h : 32 voix, Hermite, boucles, enveloppe d'amplitude, filtre passe-bas, vélocité, round robin, groupes off_by, déclenchement au relâchement) et lecteur SFZ (bank_sfz.h : héritage des en-têtes, #define / #include, notes en lettres, opcodes courants, rapport des opcodes non pris en charge). Interface : import d'un dossier dans Projects/<nom>/Banks, liste des banques du projet, rechargement avec relocalisation du chemin si le projet a bougé. Testé : 24 contrôles hors ligne (t_bank, sous ASan / UBSan : plages de touches, hauteur, couches de vélocité, boucle, enveloppe, round robin, groupes, pan, #define / default_path / #include, one_shot, opcodes ignorés signalés, fichiers manquants), fuzz des plugins ; sur S10 : l'instrument apparaît dans le menu, l'écran s'affiche, une banque de test de 3 zones se charge (1 Mo) avec la liste des opcodes ignorés, et revient après redémarrage. PAS ESSAYÉ : l'import d'un dossier par le sélecteur Android, une vraie banque SFZ du commerce ou libre, l'écoute. Limites : WAV seulement, tout en mémoire. |
| 0.78.0-alpha | 2026-11-30 | Phase 7 : contrôleur Envelope (native/dsp/envctl.h : portes triées par début avec maximum glissant des fins, attaque / maintien / déclin linéaires, relâchement depuis le niveau atteint, notes superposées, voie « envelope » du moteur dont les portes sont recalculées à chaque modification de projet depuis les notes, ou les clips pour une piste audio). Testé : 12 contrôles purs (sous ASan / UBSan), 3 contrôles moteur de bout en bout (valeur de repos, valeur de crête pendant la note, retour après le relâchement), fichier témoin v15 ; sur S10 : « + Envelope », choix de la piste et du paramètre, éditeur à 7 curseurs et refus propre sur un paramètre qui a déjà un contrôleur. Pas écouté. Limite : suit les notes écrites, pas le clavier joué en direct. Les voies créées à l'écran sont reportées dans les phases suivantes si besoin. 7.4 est terminé ; restent de la phase 7 les clips d'automation vides et ciblant volume / pan / largeur des pistes. |
| 0.79.0-alpha | 2026-11-30 | Phase 8 : lecteur SoundFont 2 (native/dsp/bank_sf2.h : parcours RIFF borné, tables phdr / pbag / pgen / inst / ibag / igen / shdr, zones globales, générateurs d'instrument + de preset additionnés, plages, accord, atténuation, pan, enveloppe de volume en timecents, filtre passe-bas, boucles, décalages, classes exclusives, 24 bits) ; BankPlayer choisit le preset (état bankpreset) et expose la liste. Testé : 14 contrôles hors ligne (t_sf2 : un .sf2 fabriqué par le test, hauteur à 1 %, boucle, héritage global, preset 2, atténuation et pan, accord de preset +12, classes exclusives, modulateurs signalés, fichier tronqué ou pas un SF2 refusé, 60 copies corrompues sans plantage sous ASan / UBSan) ; sur S10 : « Import SoundFont… » affiché, banque .sf2 chargée depuis la liste du projet, changement d'instrument (Preset One → Preset Two) et préréglage retenu au redémarrage. NON essayé : une vraie banque SF2 (General MIDI, grosse), l'import par le sélecteur de fichiers Android, l'écoute. Limites : mono par zone (les paires stéréo jouent en deux zones), pas de modulateurs ni LFO, tout en mémoire. |
| 0.80.0-alpha | 2026-11-30 | Phase 8 : lecteur Decent Sampler (native/dsp/bank_dspreset.h : lecteur XML borné maison, 20000 éléments / 64 niveaux / copie interne de la chaîne ; héritage groups → group → sample ; volumes linéaires ou en dB ; seqMode, tags). Testé : 17 contrôles (t_dspreset sous ASan / UBSan : XML, huit entrées cassées refusées, imbrication de 100 niveaux refusée, volumes, couches de vélocité, noms de notes, héritage du release, accord + boucle, pan, round robin, tags, trigger=release, éléments ignorés signalés, fichiers cassés refusés). ASan a trouvé une référence pendante du lecteur XML sur une chaîne temporaire : il garde maintenant sa copie. Défaut corrigé en passant dans BankPlayer : un échantillon déclenché au relâchement s'éteignait aussitôt (il décroissait avec son release) ; il joue maintenant jusqu'au bout. Pas essayé sur le téléphone cette fois (changement d'extension du sélecteur seulement), ni sur une vraie banque. |
| 0.81.0-alpha | 2026-11-30 | Phase 8 : hôte CLAP (native/host/clap.h, en-têtes officiels MIT dans native/host/clap_inc, zhost.exe : détection de `clap_entry`, --probe, --edit, exécution par le pont comme VST2, + mode --clapdump d'auto-test) ; l'app trouve les .clap (Plugins/CLAP, dossier commun CLAP, stockage du téléphone) et les sonde comme les VST3. Plugin de test écrit pour l'occasion (native/host/testclap, un synthé à deux paramètres). Testé : native/host/testclap/run_test.sh sous Wine de bureau, 11 contrôles : nom, instrument reconnu, 2 paramètres dont un pas à pas, silence sans note, niveau d'une note (0,177 attendu), volume 0 = silence, volume 1 = niveau doublé, note off, --probe de la sonde, un fichier qui n'est pas un plugin n'est pas pris pour un CLAP ; l'APK embarque le nouveau zhost.exe. NON essayé : sur le S10 (non connecté à ce moment : le chemin Wine + Box64 du téléphone, l'éditeur, l'enregistrement d'automation depuis l'éditeur) et avec un vrai plugin CLAP du commerce ou libre. |
| 0.81.1-alpha | 2026-11-30 | S10 reconnecté : vérification de la 0.81.0 avec le plugin de test CLAP. Vérifié : trouvé dans Plugins/CLAP et classé instrument, démarré sous Wine + Box64 (point vert), paramètres affichés avec les textes du plugin (« 89 % », « Square » : aller-retour appli → pont → plugin), note écrite dans le piano roll puis « Freeze track » : le WAV obtenu contient la note (pic 0,445 = 0,5 x 0,89 pour une onde carrée à 89 %) et du silence ailleurs, donc le son sort bien du plugin CLAP par le moteur. Défaut trouvé et corrigé : pour un plugin CLAP sans interface, le bouton Editor restait sur « Opening the editor… » (le fil d'interface n'était lancé que si le plugin en avait une) ; il répond maintenant « échec ». Non vérifié : l'éditeur d'un plugin CLAP qui en a une, l'enregistrement d'automation depuis l'éditeur, un vrai plugin du commerce ou libre, l'écoute. La piste de test (ZedokTestSynth, gelée) est restée dans le projet de test Project_4. |
| 0.81.2-alpha | 2026-11-30 | Demande : la règle (seekbar) du piano roll était recouverte par les boutons (annuler, gamme, Tools, Vel, Select, durée), donc le curseur de lecture ne pouvait pas y être saisi. Les boutons ont leur propre ligne (défilante) et la règle une ligne de 30 dp en dessous, libre sur toute la largeur ; l'alignement avec la grille est conservé (même défilement). Vérifié sur S10 : les deux lignes s'affichent, un glissement sur la règle à l'endroit où se trouvaient les boutons déplace bien le curseur (004.1.17). Coût : environ 30 dp de hauteur en moins pour la grille. |
| 0.82.0-alpha | 2026-11-30 | 9.1 + 9.2 : `Smf.kt` (lecteur/écrivain SMF sans dépendance Android) ; export format 1 à 960 ppq (piste chef d'orchestre : tempos, signatures, marqueurs ; une piste par instrument, batterie canal 10) ; import formats 0/1/2 (running status, note-on vélocité 0, notes non fermées, pistes multi-canaux séparées, SMPTE refusé, 16 Mo max, fichiers tronqués/corrompus sans plantage), dialogue d'import (tempo/signatures/marqueurs, quantification). 9 tests JVM (aller-retour, notes répétées, fuzz). Vérifié sur S10 : export de 24 notes relu par un analyseur Python indépendant (tempo 100→150 au temps 8, 3/4 au temps 4), import via le sélecteur Android → 4 pistes, 24 notes. Le test a révélé un vrai plantage (`InputStream.readNBytes` absent sur cet Android), corrigé. Non vérifié : ouverture dans FL Studio ou un autre DAW, écoute. Manque : l'import n'est pas annulable (efface l'historique). |
| 0.83.0-alpha | 2026-11-30 | 9.3 + 9.4 : « Export for FL Studio » (dossier `<nom>_FL` : un WAV 24 bits par piste, même départ et même longueur, le `.mid`, un `README.txt` avec tempos/signatures/marqueurs convertis en numéros de mesure réels et l'origine de chaque piste). Deux bugs des stems existants corrigés au passage : deux pistes de même nom s'écrasaient ; les pistes dont les notes étaient dans un autre pattern que le pattern ouvert étaient omises. Vérifié sur S10 : 9 pistes → 9 WAV identiques en taille, README juste (tempo 150 à la mesure 3,33 = après une mesure 3/4). Non vérifié : ouverture dans FL Studio, écoute ; les effets du master ne sont pas appliqués aux stems ; 9.3 reste sans option « avec/sans master », sans bus ni dither (9.7). |
| 0.84.0-alpha | 2026-11-30 | 9.7 : `native/dsp/finalize.h` (normalisation crête ou loudness BS.1770 avec plafond de crête vraie −1 dBTP ; quantification 16 bits avec dither TPDF ou noise-shaping du premier ordre, échelle propre à chaque écrivain : WAV 32767, FLAC 32768). Dialogue d'export : Level (mix complet seulement, jamais les stems) et Dither (formats 16 bits). Test natif `t_finalize` (ASan/UBSan) : une sinusoïde de 0,3 pas survit au dither et disparaît sans, noise-shaping −11 dB entre 1 et 4 kHz, cible de loudness atteinte à 0,1 LU, plafond de crête tenu, silence/NaN/fichiers courts sans effet. Vérifié sur S10 avec ffmpeg (ebur128) : −23 LUFS demandé → −23,0 mesuré ; −14 demandé → limité par le plafond (−17,0 LUFS, crête −1,0), le mix du projet étant trop chaud (l'export brut écrête, +1,1 dBFS). Non vérifié à l'oreille ; le dither n'a pas été mesuré sur un fichier exporté. |
| 0.85.0-alpha | 2026-11-30 | 9.6 : `ProjectZip.kt` (écriture/lecture d'un zip de projet sans dépendance Android : `.zedok` + Samples/Presets/Kits/Banks ; refus des chemins `..`/absolus/hors dossiers du projet, limites 50 000 fichiers et 8 Go, dossier de transit supprimé en cas d'erreur) ; File → Export project (zip) / Import project (zip) (renomme en `Nom (2)` si pris, ouvre le projet). Les chemins absolus sauvegardés sont retrouvés dans les dossiers du projet à l'ouverture (clips, états `sample` et `bank`). 5 tests JVM. Vérifié sur S10 : zip de 33 fichiers intact (`zipfile` Python), import par le sélecteur Android, copie qui s'ouvre avec ses clips alors que les dossiers de l'original étaient déplacés. Non vérifié : zip venant d'un PC, très gros projets, rechargement des échantillons du Sampler/Bank après déplacement (seul le clip audio a été vu). |
| 0.85.1-alpha | 2026-11-30 | 10.5 : `tools/test-all.sh` (tests natifs + rendus de référence du moteur + contrôle des presets + tests JVM, `ALL OK` / `SOMETHING FAILED`, `--fast`). Sa première exécution complète a trouvé : (1) `quantize` (finalize.h) pouvait sortir une marche au-delà de la pleine échelle avec l'échelle WAV, corrigé ; (2) trois presets Grain de catégorie Sample comptés à tort comme problème (silencieux tant qu'aucun échantillon n'est chargé) ; (3) le contrôle des presets du piano ne trouvait pas `piano.zpk` (variable `ZEDOK_DATA` maintenant renseignée par `build.sh`) et n'avait donc jamais été exécuté jusqu'au bout. Résultat : ALL OK en 268 s, 157 tests JVM, aucun preset régénéré différemment. Non couvert : le son à l'oreille, l'hébergement Wine, l'interface Android. |
| 0.86.0-alpha | 2026-11-30 | 9.5 écriture FLP (palier 2) : `Flp.kt` (écrivain sans dépendance Android ; mise en page de FL Studio 20.8.4, éléments TLV, notes de 24 octets, éléments de playlist de 32 octets, gabarits de canaux issus des valeurs par défaut écrites par FL ; aucun code ni ressource de FL ou de PyFLP) ; « Export for FL Studio » écrit `<nom>.flp` (tempo, titre, patterns + notes, playlist, marqueurs, signatures, un canal Sampler vide par piste d'instrument, pistes audio = clips de leurs stems, chemin PC optionnel) en plus des stems, du .mid et du README ; `tools/check-flp.py` (lecture par PyFLP). 9 tests JVM d'octets. Relu par PyFLP (Python 3.10) sur le vrai export du S10 : tempo, signature, 9 canaux, chemin d'échantillon, patterns/notes, 4 éléments de playlist, marqueur de signature corrects. La lecture indépendante a trouvé un vrai défaut avant publication : sans les trois « groupes d'affichage » du rack (Audio/Generators/Unsorted) les canaux référençaient un groupe inexistant ; et un test d'octets a trouvé un événement de chemin écrit en double. **NON vérifié : l'ouverture dans FL Studio** (pas accès) ; non écrits : plugins/presets, mixer, automation (tempos), effets, durées de pattern fixes. |
| 0.87.0-alpha | 2026-11-30 | 9.5 lecture FLP (palier 1) : `Flp.read` (en-tête, événements TLV bornés, texte Unicode/ASCII selon la version, canaux avec nom/couleur/échantillon, patterns et notes, arrangements et playlist 32 ou 60 octets, marqueurs texte et signatures ; types de marqueurs spéciaux ignorés ; refus des fichiers qui ne sont pas des projets) ; File → Import FL Studio project… (une piste Zedok Hybrid par canal avec notes, patterns, blocs de playlist, tempo/signatures/marqueurs optionnels, clips audio et automation non importés). Testé contre un VRAI projet FL Studio 20.8.4 (projet de test de PyFLP, jamais embarqué) : 19 canaux, 5 patterns, 48 notes, 2 arrangements, 22 éléments de playlist, marqueurs identiques à ceux de PyFLP ; fuzz de fichiers tronqués/corrompus sans plantage ; sur S10 : import → 12 pistes, 2 patterns, 48 notes, 5 blocs, tempo 69,42 ; ré-export relu par PyFLP avec les mêmes notes. Deux défauts trouvés par ce fichier réel : les marqueurs de pattern créaient un arrangement fantôme ; les marqueurs « spéciaux » (position + type dans l'octet haut) mélangeaient les marqueurs suivants. Non vérifié : projets d'autres versions de FL (éléments de 60 octets lus d'après la description de PyFLP), plusieurs arrangements, l'écoute. |
| 0.87.1-alpha | 2026-11-30 | 10.6 (début) : tempo tap (`TapTempo.kt`, moyenne des 8 derniers intervalles, remise à zéro après 2 s, bornes 30 à 300) dans le dialogue Tempo. 6 tests JVM ; sur S10 6 appuis → 106,3 BPM appliqués (adb ajoute ~65 ms par appui). Restent pour 10.6 : MIDI learn / CC, MIDI out, synchro d'horloge, piste vidéo, mastering, MPE. |
| 0.88.0-alpha | 2026-11-30 | 10.6 : MIDI learn (`MidiMap.kt`, CC → master / sélection volume / pan / paramètre du plugin sélectionné), stocké dans les réglages. 5 tests JVM ; UI vérifiée sur S10, **chemin CC non testé faute de clavier** ; pas de soft takeover. Restent : MIDI out, synchro d'horloge, piste vidéo, mastering, MPE. |
| 0.89.0-alpha | 2026-12-01 | 10.6 : MIDI out (`MidiSync.kt` calculs, `MidiOut.kt` port USB + thread `MidiOutDriver`) : horloge 24/noire, Start/Continue/Stop + position, notes de la piste sélectionnée et notes jouées en direct, canal au choix. 4 tests JVM ; UI et lecture sans appareil vérifiées sur S10, **jamais envoyé à un vrai appareil**. Restent : horloge entrante, MIDI out Bluetooth, piste vidéo, mastering, MPE. |
| 0.90.0-alpha | 2026-12-01 | 10.6 : MIDI clock in (`ClockIn.kt`, parser : Song Position + octets temps réel) : tempo depuis l'horloge, Start/Continue/Stop, position. 7 tests JVM ; case vérifiée sur S10, **jamais piloté par une vraie horloge**. Suiveur, pas calé à l'échantillon. Restent : MIDI out Bluetooth, piste vidéo, mastering, MPE. |
| 0.91.0-alpha | 2026-12-01 | 10.6 : aide au mastering (`Mastering.kt`, `measureMix`/`matchMasterTo`) dans les mesures du master : mesure du mix entier (LUFS intégrés + crête vraie) puis volume master vers −14 / −9 / −23 LUFS sans dépasser −1 dBTP (max +12 dB). 4 tests JVM ; sur S10 −9,6 LUFS / +4,9 dBTP mesurés, −5,9 dB appliqués, remesuré −15,4 LUFS / −1,5 dBTP (prévu −15,5 / −1,0 : estimation de crête prudente). Pas écouté. Restent : MIDI out Bluetooth, piste vidéo, MPE. |
| 0.92.0-alpha | 2026-12-01 | 10.6 : MIDI out Bluetooth (`MidiInput.openWithInput`, `MidiOut` réutilise l'appareil BLE ouvert ; appareil sans sortie accepté). **Jamais essayé avec un appareil Bluetooth.** Reste : MPE ; piste vidéo abandonnée pour l'instant (décision du 2026-12-01) ; objectif 1.0.0. |
| 0.59.0-alpha | 2026-11-28 | Phase 4 : effets sur les bus, compensation de latence des chemins (4.5 partielle) ; vérifié sur S10 : mixer, bus, envoi, gel, effet de bus (sans écoute) |
| 0.58.0-alpha | 2026-11-28 | Phase 4 : gel / dégel de piste (4.6) ; correction de la fuite d'un fondu de piste muette au 1er bloc du rendu ; non vérifié sur le S10 |
| 0.57.0-alpha | 2026-11-28 | Phase 4 (1re partie) : bus, sorties de piste, envois pré/post ; format 6. Non vérifié sur le S10 (téléphone non connecté) |
| 0.56.0-alpha | 2026-11-27 | Phase 3 : marqueurs, carte de tempo, signatures (règle) ; format 5 |
| 0.55.0-alpha | 2026-11-27 | Phase 2 : Rack (step sequencer), mode Song / Pattern. Reste de la phase 2 : navigateur (2.8), voir feuille |
| 0.54.0-alpha | 2026-11-27 | Phase 2 (1re partie) : patterns, playlist (voie de patterns), format 4 |
| 0.53.0-alpha | 2026-11-27 | Phase 1.9 : slide notes (Hybrid, Sampler). Phase 1 terminée |
| 0.52.0-alpha | 2026-11-27 | Phase 1 : ghost notes, pinceau, accords, quantize, humanize, strum, arpège, riff, LFO d'événements (menu Tools) |
| 0.51.0-alpha | 2026-11-27 | Phase 1.2 : propriétés par note (pan, cutoff, résonance, hauteur fine, release), format 3 |
| 0.50.0-alpha | 2026-11-27 | Phase 1.1 : éditeur de vélocité sous le piano roll |
| 0.49.9-alpha | 2026-11-27 | Phase 0.5 : graphe de routage du moteur (bus), rendu inchangé bit pour bit ; phase 0 terminée |
| 0.49.8-alpha | 2026-11-27 | Phase 0.4 : undo/redo unique pour tout le projet (File → Undo/Redo, pile nommée de 100 actions) |
| 0.49.7-alpha | 2026-11-27 | Phase 0.3 : format de projet versionné (migrations, refus des fichiers plus récents, tests avec projets témoins) |
| 0.49.6-alpha | 2026-11-27 | Phase 0.1/0.2 : tempo, position, début de mesure et état de lecture transmis aux plugins Windows (VST2 mesuré, VST3 non mesuré) |

## Notes d'architecture de référence (pour reprendre après une coupure)

- Moteur : `app/src/main/cpp/engine.{h,cpp}` (mixTracks, largeur stéréo, declick/fade-in), `plugin_bridge.h` (hôte natif et Wine), `native/dsp/*.h` (processeurs natifs, `registry.cpp`).
- Modèle : `model/DawModel.kt`, `DawViewModel.kt` (attention à l'ordre d'initialisation : `load()` est appelé depuis le constructeur), `ProjectStore.kt`.
- UI : `ui/PianoRoll.kt`, `ArrangeView.kt`, `MixerView.kt`, `ClipEditor.kt`, `nplug/*`.
- Outils hors ligne : `native/dsptest` (render, fuzz), `native/presets/build.sh`.
- Mémoire de session : `~/.claude/projects/-home-david-dev-android-ZedokMusic/memory/`.
