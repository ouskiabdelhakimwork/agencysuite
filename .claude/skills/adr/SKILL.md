---
name: adr
description: "Rédige ou révise un ADR d'AgencySuite dans docs/adr quand une décision d'architecture a été prise dans le chat projet. À utiliser seulement quand le développeur le demande ou que le plan du lot le prévoit."
---

# ADR

Les décisions se prennent dans le chat projet (`03-decisions-architecture.md`) ; Claude Code ne fait que les écrire dans `docs/adr`.

1. Trouve le prochain numéro (`Glob docs/adr/*`) et vérifie qu'aucun ADR n'existe déjà sur le sujet (Grep). S'il existe, propose de le réviser.
2. Reprends le format des ADR existants : ouvre le plus récent et copie sa structure (titre, statut, date, contexte, décision, conséquences).
3. Écris en français, sans inventer de décision : si un point n'est pas tranché, note-le comme question ouverte.
4. Signale dans le compte rendu du lot qu'un ADR a été ajouté ou révisé, pour mise à jour de `03-decisions-architecture.md`.
