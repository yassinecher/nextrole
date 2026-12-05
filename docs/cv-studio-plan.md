# nextrole — CV Studio (plan du 01/12/2026)

Ce plan répond à la demande « AI CV Studio » en 16 points. Il remplace le lot G du plan d'amélioration (`docs/improvement-plan.md`).

Il garde les règles du projet :
- 5 services au plus ;
- l'IA gratuite NVIDIA, et aucune donnée d'identité dans les prompts ;
- rien d'inventé : ni poste, ni diplôme, ni certification, ni résultat ;
- aucune nouvelle installation sans accord.

## 1. Ce qui existe (audit)

| Domaine | Code actuel | Limite |
|---|---|---|
| CV | `career.cvs` : **un seul CV par personne** (clé `user_id`), un arbre FR/EN (`CvTree`), des versions (`cv_versions`) qu'on peut restaurer, traduction FR↔EN | Pas plusieurs CV, pas de CV principal, pas de cible (poste, secteur) |
| Modèles | 3 modèles (`original`, `classique`, `compact`), 1 ou 2 pages, aperçu en direct (`cv-sheet.ts`), PDF par l'impression du navigateur (`/cv/imprimer`, A4) | Pas de couleurs, de polices, de marges, d'ordre des sections ni de photo |
| Import | `CvImport` : PDF/Word → profil, l'utilisateur accepte avant | Aucune revue du CV importé |
| CV pour une offre | `OfferCv` (tâche IA `cv.offer`) : choisit, réordonne, vérifie contre le CV, n'invente rien | Seulement depuis une candidature, pas depuis une description collée ni un objectif libre |
| Questions | Entretien de départ : une question à la fois, l'utilisateur accepte ce qui entre dans le profil | Pas de questions ciblées sur un CV ou un poste visé |
| Contexte | `CandidateContext` (lot A), `GET /api/career/context` | — |
| Correspondance | `Facts` : compétences trouvées ou manquantes, `offer.match` | Pas d'analyse des manques face au marché, ni de certifications, ni de feuille de route |

## 2. Lots

| Lot | Contenu | Points | Taille | Dépend de | Fichiers |
|---|---|---|---|---|---|
| **CV-1 Bibliothèque** | Plusieurs CV par personne : nom, poste visé, secteur, offre liée, un CV principal. Créer, dupliquer, renommer, supprimer, historique propre à chaque CV, comparer deux versions. La migration fait de l'ancien CV le CV principal. `/api/career/cv` continue de servir le CV principal (rien ne casse). | 2, 12, 13 | L | — | `cv/CvRepository`, `CvService`, `CvController`, migration, `pages/career/cv.ts`, nouvelle page « Mes CV » |
| **CV-2 Design** | 12 modèles, chacun marqué « lisible par les logiciels de recrutement (ATS) » ou non. Couleur, police, taille, marges, espacement, colonnes, ordre et affichage des sections, photo facultative (jamais envoyée à l'IA). Aperçu en direct, deux modèles côte à côte. Le PDF est imprimé par le même composant que l'aperçu, donc identique. | 11 | L | — | `CvTree` (partie `design` seulement), `cv-sheet.ts`, `cv-print.ts`, nouveau `cv-design.ts` |
| **CV-3 Progresser** | Les compétences demandées par **les offres indexées dans nextrole** pour le poste visé (« demandé dans 34 offres sur 80 »), les manques face au CV, un catalogue de certifications **vérifié dans la doc officielle** (AWS, Microsoft, NVIDIA, Google Cloud, Cisco, Oracle, CompTIA, Red Hat), avec le type (certification, cours, parcours, attestation de suivi), le prix seulement s'il est vérifié, et la date de vérification. Des projets pratiques à faire. Une feuille de route par phases avec un suivi (à faire, en cours, fait). Ce qui est fait peut entrer dans le profil, après accord. | 7, 8, 9, 10, 13 | L | — | nouveau paquet `career/growth`, nouvelles pages « Progresser » |
| **CV-4 Revue et corrections** | Revue d'un CV : contenu, présentation, ATS, pertinence pour le poste visé. Les scores sont présentés comme des estimations, jamais comme une prédiction. Contrôles ATS faits par le code (titres de section, dates, longueur, colonnes), et avis de l'IA. Chaque correction montre l'original, la proposition et la raison, avec Accepter, Refuser ou Modifier. Une correction acceptée crée une nouvelle version : rien n'est écrasé. Revue automatique après un import. | 4, 5 | M | CV-1 | nouveau `cv/review` |
| **CV-5 CV par objectif** | « Créer un CV » depuis le profil, un CV importé, une offre, une description collée ou un objectif libre. L'IA choisit, réordonne et reformule seulement à partir des faits. Pour un changement de secteur (exemple : ingénieur vers restaurant), elle met en avant les compétences transférables prouvées. Elle pose des questions sur ce qui manque, une à la fois, qu'on peut passer ; les réponses entrent dans le profil après accord, puis le CV est régénéré. Comparaison avec une description de poste : ce qui correspond, ce qui manque, ce que le candidat ne remplit pas. | 1, 3, 6 | L | CV-1 | nouveau `cv/target`, réutilise `OfferCv` |

Les lots CV-1, CV-2 et CV-3 touchent des fichiers différents : ils peuvent avancer en même temps. CV-4 et CV-5 viennent après CV-1.

Les trois langues avec la mise en page de droite à gauche (point 14) restent dans le lot I du plan d'amélioration, pour toute la plateforme.

## 3. Règles pour tous les lots

- Une tâche IA par fonction, déclarée dans `ai/model/Tasks.java`. La sortie est en JSON, validée par le code avant d'être enregistrée.
- Chaque fait affiché vient du CV, du profil ou d'une réponse de l'utilisateur. Une compétence demandée par une offre n'entre jamais dans un CV parce que l'offre la demande.
- Les chiffres du marché viennent des offres indexées par nextrole, jamais d'une statistique inventée.
- Une certification n'apparaît que si sa page officielle a été lue. Le lien officiel et la date de vérification sont affichés. nextrole n'appelle pas ces sites quand il tourne.
- Une attestation de suivi de cours n'est jamais présentée comme une certification.
- Les tests n'appellent jamais la vraie IA.
- Les lots ne déploient pas eux-mêmes : le déploiement est groupé.

## 4. Critères d'acceptation (point 16)

| # | Scénario | Lot |
|---|---|---|
| 1 | Un CV importé reçoit une revue complète | CV-4 |
| 2 | L'IA pose des questions sur ce qui manque | CV-5 |
| 3 | Chaque correction est acceptée une par une | CV-4 |
| 4 | Plusieurs CV pour plusieurs secteurs | CV-1, CV-5 |
| 5 | Un ingénieur obtient un CV de restaurant crédible, sans expérience inventée | CV-5 |
| 6 | Un CV Java tiré de l'expérience réelle | CV-5 |
| 7 | Comparaison avec une vraie description de poste | CV-5 |
| 8 | Compétences manquantes et certifications | CV-3 |
| 9 | Expériences pratiques à acquérir | CV-3 |
| 10 | Feuille de route personnelle | CV-3 |
| 11 | Modèles personnalisables | CV-2 |
| 12 | Le PDF est identique à l'aperçu | CV-2 |
| 13 | Les versions restent séparées et récupérables | CV-1 |
| 14 | Ce qui est fait met à jour le profil | CV-3 |
| 15 | Les autres modules lisent les mêmes informations | CV-1, CV-3 (par `CandidateContext`) |
