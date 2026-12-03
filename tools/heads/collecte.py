"""Liste les skins de tête écrits dans des dossiers de serveur (modèles BlockDisplayCreator, configs de plugins) : les
valeurs « textures » en base64 et les adresses textures.minecraft.net. Une ligne par skin (son empreinte), triées, sur la
sortie standard. Sert à mettre dans le pack les têtes d'un nouveau modèle sans les tenir à la main dans une liste.
Usage : python3 -I tools/heads/collecte.py <dossier ou fichier>...
Lit les .yml, .yaml, .json, .txt et .mcfunction de moins de 8 Mo ; un chemin absent est passé sans erreur."""
import base64
import binascii
import os
import re
import sys

EXTENSIONS = ('.yml', '.yaml', '.json', '.txt', '.mcfunction')
TAILLE_MAX = 8 * 1024 * 1024
ADRESSE = re.compile(r'textures\.minecraft\.net/texture/([0-9a-fA-F]{40,})')
# une valeur « textures » commence toujours par {"textures": en base64, donc par eyJ
VALEUR = re.compile(r'eyJ[A-Za-z0-9+/_-]{20,}={0,2}')


def empreintes(texte):
    trouvees = {m.lower() for m in ADRESSE.findall(texte)}
    for valeur in VALEUR.findall(texte):
        brut = valeur.replace('-', '+').replace('_', '/')
        try:
            decode = base64.b64decode(brut + '=' * (-len(brut) % 4)).decode('utf-8', 'replace')
        except (binascii.Error, ValueError):
            continue
        trouvees.update(m.lower() for m in ADRESSE.findall(decode))
    return trouvees


def fichiers(chemin):
    if os.path.isfile(chemin):
        yield chemin
        return
    for dossier, _, noms in os.walk(chemin):
        for nom in noms:
            if nom.lower().endswith(EXTENSIONS):
                yield os.path.join(dossier, nom)


def main(chemins):
    toutes = set()
    for chemin in chemins:
        for f in fichiers(chemin):
            try:
                if os.path.getsize(f) > TAILLE_MAX:
                    continue
                with open(f, encoding='utf-8', errors='replace') as lu:
                    toutes |= empreintes(lu.read())
            except OSError as erreur:
                print(f'illisible : {f} ({erreur})', file=sys.stderr)
    sys.stdout.write(''.join(e + '\n' for e in sorted(toutes)))


if __name__ == '__main__':
    main(sys.argv[1:])
