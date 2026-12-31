# GeyserDisplayEntity (version MineQuack)

Extension [Geyser](https://geysermc.org) qui rend visibles aux joueurs **Bedrock** les `block_display` et `item_display` de Java.
Geyser les ignore : Bedrock n'a pas ces entités. Cette version est celle du réseau MineQuack.

## Ce qu'elle dessine

| Java | Sur Bedrock |
|---|---|
| Bloc simple (1 bloc, sans rotation) | Le bloc exact, par un `falling_block` figé. |
| Bloc étiré, réduit ou tourné | Le « cube » du pack : la plus grosse boîte du modèle, avec les vraies textures, à n'importe quelle échelle et rotation. |
| Tête de joueur (`player_head` avec profil) | La tête avec son skin, dessinée comme Geyser dessine une tête posée. Elle reste toujours droite, avec une taille moyenne. |
| Objet d'un bloc vanilla (laine, dalle…) | Comme un bloc. |
| Objet plat vanilla (épée, flèche, poisson…) | Une plaque d'un pixel d'épaisseur avec la texture de l'objet, placée comme Java (`item/generated`, `item/handheld`). Une seule face, vue des deux côtés : de dos, l'objet est retourné, comme en Java. |
| Coffre (dessiné en Java par un rendu à part, sans modèle de bloc) | Une boîte de 14 × 14 × 14 pixels, avec la texture la plus proche (planches, obsidienne, cuivre). |
| `text_display` | Traduit par Geyser : depuis son build 1311, un texte primitif Bedrock, dans le monde, à sa taille et sa rotation Java, caché derrière les murs. Cette version garde sa forme à une plaque de couleur étirée (texte vide à fond coloré), et ne montre pas un texte à un joueur Bedrock à plus de `text-displays.max-distance` blocs (24 par défaut, 0 = seulement la distance de vue Java). |
| Pot de fleurs (`flower_pot`, `potted_*`) | La boîte extérieure du pot (terre cuite autour, terre dessus), au lieu du seul cube de terre. |

### Glissement (manèges, canards, ballons)

Java ne déplace pas un display d'un coup : le client glisse vers la nouvelle position pendant `teleport_duration` ticks, et vers la nouvelle transformation pendant `interpolation_duration` ticks. Un manège qui n'envoie sa position que tous les 10 ou 20 ticks reste donc fluide sur Java. Bedrock ne connaît pas ces durées : sans rien faire, la pièce saute d'un coup, et une pièce tournée en avance pour compenser le glissement reste en biais.

Cette version reproduit le glissement :
- **Position** : pour un display qui n'est passager de rien, le proxy envoie la position intermédiaire à chaque tick, pendant `teleport_duration`. Ses passagers suivent sur le client.
- **Rotation et transformation du cube** : la propriété `geyser:i_dur` donne au pack la durée du glissement. Le pack passe d'une valeur à l'autre de façon linéaire, avec `math.lerprotate` pour les angles. Cela ne coûte aucun paquet en plus.
- **Têtes de joueur** : elles glissent aussi (position, lacet, taille), à chaque tick.

### Passagers

Java assoit un joueur 0,6 bloc sous le display qu'il monte (un display n'a pas de taille). Geyser, qui ne connaît pas ce véhicule, l'assoit aux 3/4 de la hauteur de l'entité Bedrock : environ un bloc trop haut. Cette version replace le joueur à la bonne hauteur (`setPassengers`). Mesure faite sur un client Bedrock : les yeux à 1,01 bloc au-dessus du display, contre 1,02 en Java. `general.rider-seat-offset` (en blocs, 0 par défaut) corrige encore si une version de Bedrock assoit autrement.

Un display qui monte un display qui bouge (cabines d'une grande roue) est dessiné en cube et non en `falling_block` : Bedrock fait dériver un `falling_block` passager d'un véhicule en mouvement.

Bedrock tourne un passager avec son véhicule, et le corps d'une entité y suit sa tête avec du retard, puis la rattrape d'un coup. Un `item_display` vide qui porte des blocs (la racine d'une figure de carrousel) garde donc sur Bedrock une rotation nulle : ses blocs ont déjà leur propre lacet dans le cube, ils ne tournent plus deux fois et ne pivotent plus d'un coup.

### Distance d'affichage (Bedrock)

Un client Bedrock, un téléphone surtout, ralentit avec beaucoup de displays en vue, et il ignore `view_range`. Cette version ne lui envoie pas un `block_display` ou un `item_display` plus loin que Java ne le dessinerait (`view_range` × 64 blocs, `displays.use-view-range`), ni plus loin que `displays.max-distance` (48 par défaut, 0 = sans limite). Un groupe (un display et les displays qui le montent : une figure de carrousel) se décide d'un bloc, d'après celui qui porte les autres, avec la plus grande portée du groupe. Décidées pièce par pièce, à des moments différents, les pièces d'un manège qui tourne se séparaient près de la limite. Un groupe qui bouge a une marge de 8 blocs (2 sinon).

### Limites

- Escaliers, portes, barrières reliées : seule la plus grosse boîte est dessinée.
- Panneaux, têtes de mob (creeper, zombie…) : visibles seulement s'ils sont simples.
- Les rotations internes d'un modèle (fleurs en croix) ne sont pas appliquées. Les blocs teintés prennent la couleur des plaines.
- Les cadres d'objets « meubles » du fork d'origine sont coupés. Ils passaient par un registre que Geyser 2.12 b1278 a retiré.

## Origine et modifications (AGPL-3.0, article 5)

Ce code est une œuvre dérivée, sous la même licence ([LICENSE](LICENSE), GNU AGPL v3).

- **GeyserDisplayEntity**, [GeyserExtensionists](https://github.com/GeyserExtensionists/GeyserDisplayEntity) (zimzaza4, xSquishyLiam et contributeurs), d'après la branche *display-entities* de Kas-tle. Version reprise : commit `3d22bff` du 01/11/2026, qui apporte les têtes de joueur (#45) et la compatibilité avec Geyser 2.12 (#41, #43, #44).
- **Fork imaginefun** ([imaginefun/GeyserDisplayEntity](https://github.com/imaginefun/GeyserDisplayEntity), d'après Sunny-SMP et le Conditoris Development Team) : dessin des blocs (falling block et cube du pack), données `block_render.tsv` et sources du pack (`pack/`). Version reprise : commit `3dfb9d2` du 30/10/2026.

**Modifié par MineQuack le 09/11/2026 :**
- fusion des deux branches ;
- têtes de joueur greffées dans le système de « genres » du fork : `placeHead` lit la transformation Java brute ;
- Geyser 2.12 b1278 et plus récent : `build(false)` pour un genre non dessiné, et cadres d'objets coupés ;
- construction sans Gradle, avec `tools/build-minequack.sh`.

**Modifié par MineQuack le 09/11/2026, version minequack.2 :** glissement des positions, des rotations et des transformations (voir plus haut) :
- `ItemDisplayEntity` et `SlotDisplayEntity` : lecture de `teleport_duration` et de `interpolation_duration` ;
- pack (`pack/animations/geyser_block.animation.json`, `pack/entity/*.json`) : glissement du cube, appliqué au pack construit par `tools/patch_pack.py`, qui change aussi sa version.

**Modifié par MineQuack le 09/11/2026, version minequack.3 :**
- `ItemDisplayEntity` : les angles d'Euler envoyés au pack restent au plus près des précédents (`closestAngles`), ce qui supprime les tours complets d'une pièce qui tourne ; un display passager d'un display qui bouge est dessiné en cube ; liens véhicule et passagers renvoyés quand une pièce change de genre ;
- `BlockShapes`, `BlockDisplayEntity` : boîte de remplacement pour les coffres ;
- `TurnedTextDisplayEntity` : le décalage d'un `text_display` tourne avec son lacet ;
- pack : texte « Accroupis-toi pour descendre » (`pack/texts/`, ajouté au pack construit par `tools/patch_pack.py`).

**Modifié par MineQuack le 09/11/2026, version minequack.5 :**
- `ItemDisplayEntity` : hauteur des joueurs assis (voir « Passagers ») ;
- objets plats : formes et transformations dans `BlockShapes` et `ItemDisplayEntity`, 760 objets dans `block_render.tsv`, ajoutés au pack par `tools/flat_items_pack.py`.

**Modifié par MineQuack le 09/11/2026, version minequack.6 :**
- `ItemDisplayEntity` : rotation nulle sur Bedrock pour un `item_display` vide (voir « Passagers ») ;
- `TurnedTextDisplayEntity`, `ConfigManager`, `config.yml` : textes cachés au-delà de `text-displays.max-distance` blocs.

**Modifié par MineQuack le 09/11/2026, version minequack.7 :**
- `SlotDisplayEntity`, `GeyserDisplayEntity` : lecture de `view_range` ; `ItemDisplayEntity`, `ConfigManager`, `config.yml` : distance d'affichage (voir plus haut) ;
- `TurnedTextDisplayEntity` : noms `bedrock:hide` / `bedrock:<texte>` ;
- `block_render.tsv` : boîte extérieure des pots de fleurs (`tools/pot_shape.py`).

**Modifié par MineQuack le 09/11/2026, version minequack.8 :** distance d'affichage décidée par groupe, marge plus large pour ce qui bouge (`ItemDisplayEntity`).

**Modifié pour SkyHand le 23/11/2026 (version skyhand.4) :**
- têtes de joueur dessinées par le cube de bloc, avec leur vraie taille et leur rotation : chaque skin connu devient un cube de 8 × 8 × 8 pixels dont les six faces sont des textures du pack (`tools/heads_pack.py`, `BlockShapes.loadHeads`, `ItemDisplayEntity.showHead`). Un skin inconnu garde la tête droite et s'ajoute à `unknown-heads.txt` dans le dossier de l'extension, pour la construction suivante ;
- version du pack tirée de son contenu : un client Bedrock ne garde plus d'anciennes textures pour de nouveaux indices ;
- construction pour Geyser Standalone (`tools/build-skyhand.sh`) et construction complète depuis le client Java (`tools/skyhand-build.sh`).

**Modifié pour SkyHand le 23/11/2026 (skyhand.5) :**
- tête avec calque « chapeau » : cube de 8,5 px comme Java (le chapeau déborde de 0,25 px), faces en textures entières de 8 × 8 (drapeau 16 de `geyser:b_flags`) ;
- cadres invisibles (`HiddenFrameEntity`) : dessinés en cadre lumineux Bedrock, rendu transparent par le pack du serveur ; un cadre lumineux visible devient un cadre normal.

**Modifié pour SkyHand le 27/11/2026 (skyhand.6) :** Geyser 1311 dessine les `text_display` en texte primitif (plus de nametag). `TurnedTextDisplayEntity` suit : décalage tourné par `getBaseTranslation` (Geyser le lit pour placer le texte), distance maximale passée à la distance de rendu Bedrock du texte (`getViewDistance`), noms `bedrock:hide` / `bedrock:<texte>` retirés (un texte posé sur une table se lit maintenant sur Bedrock comme sur Java, et rien ne s'en servait).

**Modifié pour SkyHand le 03/12/2026 (skyhand.7) :** plus rien hors de Geyser, ni liste de têtes à tenir.
- Têtes : l'extension note chaque skin que Geyser dessine pour un joueur Bedrock (`heads.txt` dans son dossier, `skyhand/HeadLibrary`) : une tête dans un affichage (`ItemDisplayEntity.showHead`), une tête que Geyser traduit lui-même dans un inventaire ou posée (`skyhand/SkullWatch`, qui regarde les recherches dans le registre des crânes de Geyser). Au démarrage, les premières ont leurs faces ajoutées au pack de l'extension (`skyhand/HeadPack`, skins gardés dans `skins/`), les secondes deviennent des crânes personnalisés de Geyser (`GeyserDefineCustomSkullsEvent`). Un skin pas revu depuis `heads.forget-after-days` jours est oublié.
- Geyser Standalone : chaque nouveau build de Geyser est téléchargé (sha256 vérifié) sur le jar en marche, et Geyser redémarre quand aucun joueur Bedrock n'est connecté et que quelque chose attend un démarrage (nouveau build, nouvelles têtes), au moins tous les `restart.max-days` jours (`skyhand/Maintenance`) ; le script de lancement de Geyser le relance.
- Définitions des affichages construites par réflexion (`build()` depuis Geyser 1316, `build(boolean)` avant) : un tel changement de Geyser ne demande plus de nouvelle construction de l'extension. Ce qui touche à l'intérieur de Geyser s'éteint seul s'il change, avec une ligne dans le journal.
- `tools/heads_pack.py`, `heads.tsv` et la liste du dépôt sont retirés : `tools/skyhand-build.sh` ne construit plus que les blocs et les objets.

**Modifié pour SkyHand le 24/12/2026 (1.0.16-skyhand.5) :** les joueurs Bedrock entrent encore quand Microsoft ne répond pas (`skyhand/MicrosoftKeys`). Geyser vérifie chaque connexion avec des clés lues chez Microsoft et les relit toutes les heures : les dernières lues servent maintenant jusqu'aux suivantes. Un redémarrage qui peut attendre attend que Microsoft réponde, car Geyser refuse de démarrer sans lui.

**Modifié pour SkyHand le 31/12/2026 (1.0.16-skyhand.6) :** relu côte à côte avec Java, au vrai client Bedrock 1.26.71.
- Les côtés gauche et droit de chaque tête de joueur et de chaque bloc dessiné en cube étaient échangés : dans un fichier de géométrie Bedrock, `east` est le côté de -X (`BEDROCK_FACE` de `tools/block_renderer/generate.py`).
- Plaque de couleur (texte vide à fond coloré, étiré pour faire un liseré ou un panneau) : elle garde sa forme. Un texte Bedrock n'a qu'une échelle ; la plaque est réécrite avec le nombre d'espaces et de lignes qui lui donne la bonne forme (`FittedTextDisplayEntity`, ancien `TurnedTextDisplayEntity`).
- Le décalage d'un texte n'est plus tourné ici : Geyser le fait maintenant, et le tourner deux fois plaçait du mauvais côté les textes d'un panneau tourné vers l'est ou l'ouest.
- `text-displays.max-distance` passe de 10 à 24 blocs : pas plus de travail pour la carte graphique, et le nom des box se lit dès l'arrivée.
- `block-displays.force-cube` passe à `true` : depuis Bedrock 1.26.70, un `falling_block` oublie le sens de son bloc (une bûche couchée se dressait).

**Modifié pour SkyHand le 31/12/2026 (1.0.17-skyhand.7) :** un bloc affiché a sa vraie forme et son vrai sens, et se dessine en une fois.
- Le pack ne dessinait que la plus grosse boîte de chaque bloc, avec l'image posée comme sur un cube : un escalier devenait une dalle, une barrière un poteau, et une chaîne, une bougie, un bouton ou une lanterne n'étaient presque pas visibles. Chaque modèle a maintenant sa géométrie dans le pack, avec toutes ses boîtes, leurs rotations et la place de leurs images (`Generator.baked` de `tools/block_renderer/generate.py`). Les blocs de même forme partagent la même : 690 géométries pour tout le jeu.
- Une seule image et un seul dessin par bloc et par tête. Il y en avait six, un par face, chacun avec ses calculs à chaque image. Un bloc qui montre plusieurs textures les a côte à côte dans une image ; toutes les têtes sont les cases d'une seule grande image (`HeadPack`), au lieu de six petites images chacune. L'extension envoie deux numéros, `geyser:b_model` et `geyser:b_texture`, à la place d'une boîte et de six faces.
- La rotation donnée par l'état du bloc (`x` et `y` de son fichier `blockstates`) est faite par l'extension, qui tourne le bloc entier autour de son centre : les cerclages d'un tonneau couché et l'écorce d'une bûche couchée sont dans le bon sens (`BlockShapes.Drawn`).
- Barrières, murets, vitres et barreaux : toutes les pièces reliées sont dessinées ensemble. Un côté haut d'un muret est dessiné bas, et un bloc qui a plus de 64 états reliés (redstone, bibliothèque ciselée) garde sa pièce principale.
- Une rotation propre à un os ne marche pas : le jeu la partage entre les géométries dont les os ont le même nom. Elle est donc mise sur les cubes.
- `entity_alphatest` ignore `uv_anim` : les têtes utilisent `conduit_wind`, le même avec `USE_UV_ANIM`. L'image des têtes tient dans 2048 pixels jusqu'à 10 700 têtes.
- Mesuré le 31/12 sur PC au spawn, sans limite d'images : 77 images par seconde, contre 41 à 50 avant. Le pack se télécharge et s'installe en 10 s.
- Restent absents : bannières, panneaux, lits et ce que le jeu dessine sans modèle. Les coffres gardent leur boîte de remplacement. Un objet qui a sa propre pose (une enclume dans un cadre) prend celle d'un bloc ordinaire.
- `tools/pot_shape.py` est retiré : un pot de fleurs a maintenant toutes ses boîtes.

**Modifié pour SkyHand le 31/12/2026 (1.0.17-skyhand.8) :** plus de modèle déformé à la première rencontre, plus de fenêtre perdue.
- Têtes connues d'avance (`heads.scan` de `config.yml`, `HeadLibrary.scan`) : une tête qu'aucun joueur Bedrock n'avait encore vue s'affichait droite et sans sa taille, et le modèle restait déformé jusqu'au démarrage suivant de Geyser. L'extension lit maintenant les fichiers des modèles, au démarrage puis toutes les 10 minutes, dans des dossiers et dans les jars d'un dossier (`…/plugins/*.jar`) : une scène rangée dans le jar de son plugin compte aussi, et un plugin ajouté ou retiré n'a rien à y changer. Une empreinte que Mojang ne connaît pas est oubliée sans bruit.
- Fenêtre qui arrive pendant que le chat, un inventaire ou le menu pause est ouvert (`skyhand/PatientForms`) : Bedrock la refuse (`USER_BUSY`) et Geyser la croyait fermée par le joueur. Elle est renvoyée chaque seconde jusqu'à ce qu'elle s'affiche, deux minutes au plus.

**Modifié pour SkyHand le 31/12/2026 (1.0.17-skyhand.9) :** les têtes nouvelles attendent une seule relance par jour.
- Une tête de plus change la version du pack, et chaque joueur Bedrock retélécharge tout. Geyser se relançait à chaque tête nouvelle dès que personne n'était connecté : 7 fois en une semaine. Elles attendent maintenant une seule relance par jour, entre les deux heures de `restart.heads-between` (`06:15-09:00`), quand aucun joueur Bedrock n'est connecté.
- Toute autre relance (nouveau build de Geyser, `restart.max-days`, à la main) redonne exactement les têtes du dernier pack, notées dans `pack-heads.txt` (`skyhand/PackHeads`) : même version, rien à retélécharger. Pour prendre les têtes nouvelles tout de suite, supprimer ce fichier et relancer Geyser. Une valeur vide rend l'ancien comportement.

**Modifié pour SkyHand le 31/12/2026 (1.0.17-skyhand.10) :** un texte affiché ne perd plus la fin d'une ligne.
- Geyser coupe lui-même les lignes et compte certaines lettres plus larges que la police de Java (espace insécable, guillemets, accents fins) : « Acheter 1 750 000 SHC » devenait « SH » puis « C ». La largeur de ligne grandit de ce qui est compté en trop (`FittedTextDisplayEntity.TOO_WIDE`).

**Modifié pour SkyHand le 31/12/2026 (1.0.17-skyhand.11) :** un modèle porté par un joueur (compagnon) garde son corps d'un seul morceau.
- Bedrock tourne ce qui est monté sur un joueur avec le corps de ce joueur, en plus de la rotation dessinée : la première pièce, montée sur lui, se détachait des autres, montées sur elle. Une entité vide, connue de Bedrock seul, se place entre le joueur et cette pièce (`CarrierEntity`). Le pack ne change pas.

## Construire

Il faut le JDK 21 ou plus, le jar de Geyser que l'on fait tourner (ici `Geyser-Velocity`) et `velocity.jar`, pour la bibliothèque adventure.

```bash
tools/build-minequack.sh <Geyser-Velocity.jar> <velocity.jar> <GeyserDisplayEntityPack.mcpack>
```

Le script compile avec `javac --release 21` contre Geyser. Les imports `org.spongepowered.configurate` sont redirigés vers la copie que Geyser-Velocity embarque. Le script range ensuite le pack dans le jar.

Le pack (`GeyserDisplayEntityPack.mcpack`) contient des textures du jeu. Il n'est donc pas publié ici. On le construit avec `tools/block_renderer/generate.py <client.jar>`, puis `tools/build_pack.py`, à partir de son propre jar client Minecraft. La version utilisée par MineQuack part de celle du commit `3dfb9d2` du fork imaginefun, passe par `tools/patch_pack.py` (glissement et textes), puis par `tools/flat_items_pack.py <client.jar> …` (objets plats, textures tirées du jar client). Ce dernier écrit aussi le `block_render.tsv` qui va avec.

Testé avec Geyser-Velocity 2.12.1-b1298, Velocity 3.x et Paper 26.3, avec un client Bedrock 26.63.

**Modifié pour SkyHand le 31/12/2026 (1.0.17-skyhand.12) :** un plugin peut donner ses propres modèles animés au jeu Bedrock (`PackModels`, `ModelEntity`).
- Le plugin range dans son jar un dossier `bedrock/` : `pack/` (les fichiers du pack : entité, forme, animations, image) et `entities.json`, `{"espace:nom": {"properties": {"espace:valeur": maximum}, "above-feet": hauteur}}`. L'extension lit les jars des lignes de `heads.scan` qui finissent par `/*.jar`, garde une copie du dernier pack dans `models/` et refait le pack avec les têtes : un pack identique garde sa version, donc personne ne le retélécharge.
- En jeu, le plugin envoie un `item_display` dont le `custom_model_data` porte le nom de l'entité (`strings`) et les valeurs de ses propriétés (`floats`, dans l'ordre du fichier). L'objet reste caché et le modèle prend sa place, monté directement sur ce que l'objet chevauche : rien ne part pendant que le porteur marche et tourne.
- Bedrock tourne un passager avec la tête de sa monture. Pour suivre le buste, le modèle ajoute `q.ride_body_y_rotation - q.body_y_rotation` à son os principal (le siège, lui, est verrouillé à 0 degré).
- Un objet caché n'est pas « valide » pour Geyser, qui ne le retirait donc jamais : `isValid()` compte aussi le modèle.
