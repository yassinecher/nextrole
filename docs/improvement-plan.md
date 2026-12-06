# nextrole — plan d'amélioration (audit du 30/11/2026)

Ce plan répond à la demande en 15 points (« Comprehensive Platform Improvement & Development Plan »). Il part du code tel qu'il est le 30/11/2026, sur staging à https://thenextrole.tech.

Il reste dans les règles du projet :
- 5 services au plus : gateway, account, ai, coach, career ;
- IA gratuite NVIDIA par défaut, et l'accord de l'utilisateur avant tout fournisseur payant ;
- les secrets seulement dans `.env` ;
- aucune donnée personnelle dans les prompts ;
- rien n'est envoyé ni publié au nom de l'utilisateur.

## 1. Ce que l'audit a trouvé

| # | Domaine | Ce qui existe | Ce qui manque ou ne va pas |
|---|---|---|---|
| 1 | Voix | Micro du navigateur, puis Whisper sur le serveur (`/api/ai/voice`), puis réponse NVIDIA, puis voix Azure (`/api/ai/speak`), lue à 0,8. La voix du navigateur (`speechSynthesis`) sert encore de secours dans `core/speech.ts`. | Ce n'est pas du temps réel : on parle, on attend, puis on écoute. On ne peut pas couper l'IA. La voix du navigateur reste une solution de secours. Il n'y a pas de session vocale côté serveur (ni délai d'expiration, ni nettoyage). |
| 2 | Contexte personnel | Profil (`career.profile`), CV (`career.cvs` et `cv_versions`), candidatures, séances d'entraînement. Chaque fonction IA lit ce dont elle a besoin. | Aucun « contexte » central partagé : l'entretien de départ, le coach, la lettre et la préparation construisent chacun leur résumé. Les conversations passées ne sont pas réutilisées. |
| 3 | Recherche approfondie | Keejob, TunisieTravail, Tanitjobs (403), 5 API d'offres à distance, LinkedIn par Apify, Indeed France par Apify. Tri : type de contrat, puis métier, puis score du CV. Recherche par mot. 0,25 s par page. | Doublons entre sources (même offre sur Keejob et LinkedIn). Pas de vérification qu'une offre a expiré. Pas de résumé de l'offre. « Pourquoi cette offre » se limite aux compétences trouvées ou manquantes. |
| 4 | Candidatures | Tableau par étape, relance, préparation. Les statuts se changent à la main. | Aucune source externe pour mettre à jour les statuts tout seuls. |
| 5 | Coach d'entretien | Entretien de départ (texte et voix), Salle d'entraînement (séances, rapport, progrès, banque de questions). La séance a « ← Question précédente ». | Questions encore génériques. À vérifier : doublons quand on revient en arrière, attente entre deux questions. |
| 6 | Entraînement | Banque de questions, rapport, progrès. | Les questions ne s'adaptent pas aux points faibles. Les explications après une réponse sont courtes. |
| 7 | Accueil après connexion | `/app` ouvre `candidate/home.ts` (45 lignes, des raccourcis). | Ce n'est pas un tableau de bord des offres. |
| 8 | CV | Un CV par personne, avec des versions (`cv_versions`) et des modèles. | Pas de CV multiples avec un CV principal. L'entretien de départ redemande des choses déjà dans le CV. |
| 9 | Langues | L'interface est en français seulement (`<html lang="fr">`). Le CV est bilingue FR/EN. L'entretien vocal propose FR, arabe littéral et EN. | Aucune bibliothèque de traduction, aucun sélecteur de langue, pas de mise en page de droite à gauche (RTL). Tous les textes sont écrits en dur dans les gabarits : environ 70 pages. |
| 10 | Texte invisible | Les couleurs viennent du design (`design/nextrole.css`). Thème clair seulement. | À auditer page par page, en particulier « Le jour J » (`apply/prep.ts`), l'entretien et l'entraînement. |
| 11 | Robot de publication | Il n'existe pas dans nextrole. | Abandonné par décision de l'utilisateur (§3). |
| 12 | SEO | `web/public` ne contient que `favicon.ico`. | Pas de robots.txt, de sitemap.xml, de métadonnées Open Graph, de données structurées ni de lien canonique. Le site public est rendu côté navigateur seulement. |
| 13 | Fermer son compte | La suppression existe pour l'admin (`AdminUserController`, sessions coupées, événement « compte supprimé » que career écoute). | Pas de bouton « Fermer mon compte » pour l'utilisateur lui-même. |
| 14 | Doublons de fonctions | Voir les points 2, 5 et 8 : plusieurs résumés du profil, l'entretien de départ qui recopie le CV, deux enregistreurs audio (`core/voice.ts` et `practice/recorder.ts`). | Il faut un contexte unique et un seul composant audio. |

## 2. Ordre de travail proposé

Chaque lot est livré, testé (tests, smoke 48/48, page vérifiée dans le navigateur) et déployé sur staging avant de passer au suivant.

| Lot | Contenu | Points | Taille | Dépend de |
|---|---|---|---|---|
| **A** | **Contexte unique** dans career : une fonction `context(userId)` qui lit le profil, le CV principal, les candidatures et les séances, et qui sert à toutes les IA. L'entretien de départ saute ce que le CV dit déjà. | 2, 8 (en partie), 14 | M | — |
| **B** | **Fermer mon compte** : page Paramètres, confirmation en tapant un mot, explication de ce qui est supprimé, sessions et connexions Google/GitHub révoquées, données effacées dans les 5 services par l'événement existant. | 13 | S | — |
| **C** | **Accueil = tableau de bord des offres** : nouvelles offres, meilleures offres pour le CV, chiffres des candidatures, entretiens à venir, prochaine action. | 7 | M | A |
| **D** | **Texte invisible et états** : audit de contraste de toutes les pages ; correction dans les variables du design, pas page par page ; un seul composant pour le chargement, le vide et les erreurs. | 10, 14 | M | — |
| **E** | **Entretien et entraînement** : questions tirées du contexte (expériences réelles, poste visé, niveau), mélange comportemental / technique / mise en situation, pas de répétition, navigation sans doublon, explications et conseils après chaque réponse, adaptation aux points faibles. | 5, 6 | L | A |
| **F** | **Recherche approfondie, suite** (avec l'API Google, 5 recherches par jour pour un compte gratuit, §3) : doublons entre sources (titre + entreprise + ville), offres expirées retirées, résumé court et « pourquoi elle vous va » par l'IA, calculé une fois par offre et gardé en base (pas à chaque visite). | 3 | M | A |
| **G** | **CV multiples** : plusieurs CV, un CV principal, les changements entre versions, synchronisation avec le profil. | 8 | M | A |
| **H** | **Voix en temps réel** avec Gemini Live (§3) : une session vocale côté serveur en streaming, la possibilité de couper l'IA, des délais d'expiration, la reprise après coupure, le réglage de la vitesse et de la voix. Plus de voix du navigateur. | 1 | L | E |
| **I** | **Trois langues FR / EN / AR avec RTL** : extraction de tous les textes, sélecteur de langue, langue gardée dans le compte, mise en page de droite à gauche, et l'IA qui répond dans la langue choisie. | 9 | XL | D |
| **J** | **SEO** des pages publiques : robots.txt (qui exclut `/app`, `/pro` et `/admin`), sitemap.xml, titres, descriptions, Open Graph, lien canonique, données JSON-LD (Organization, WebSite), version de chaque page par langue (hreflang) après le lot I. | 12 | S puis M | I pour hreflang |
| **K** | **Statuts automatiques** à partir des actions du candidat (§3) + timeline + rappels. | 4 | S | — |

Tailles : S = moins d'une demi-journée, M = environ une journée, L = 2 à 3 jours, XL = une semaine ou plus.

## 3. Décisions de l'utilisateur (30/11/2026)

| Point | Décision | Ce que ça veut dire pour le code |
|---|---|---|
| Voix en temps réel (1) | **Google AI Studio, offre gratuite** | API Gemini Live (audio vers audio, coupure possible). La clé `GEMINI_API_KEY` est seulement dans `.env` et reste sur le serveur : le navigateur reçoit un jeton éphémère, ou passe par le service ai. Avant de coder : vérifier dans la doc officielle les limites de l'offre gratuite et l'usage des données (avec l'offre gratuite, Google peut utiliser les échanges pour améliorer ses modèles : le dire aux utilisateurs dans la page Confidentialité). Aucune donnée d'identité dans les prompts. Plus de voix du navigateur. |
| Robot de publication (11) | **Abandonné** (risque juridique) | Lot L retiré. |
| Google (3) | **Autorisé, 5 recherches par jour pour un compte gratuit** | API officielle de Google seulement, jamais de scraping de pages Google. Avant de coder : vérifier dans la doc officielle que l'API de recherche est encore ouverte aux nouveaux comptes, ainsi que son quota gratuit. Limite par utilisateur gardée en base. Le Pass peut lever la limite (à confirmer). **Mise à jour du 01/12/2026 :** l'API de recherche Google est fermée aux nouveaux clients, donc les liens Google restent ouverts par l'utilisateur lui-même. **Pas de Brave Search** (décision de l'utilisateur) : pas d'offre gratuite, et il est interdit de garder les résultats en base. |
| Statuts automatiques (4) | **Selon ce que fait le candidat dans nextrole** | Quand le candidat a ouvert le lien de candidature de l'offre (« Postuler sur le site »), l'étape suivante devient « Envoyée », marquée « automatique » et qu'on peut annuler en un clic. Aucune lecture de boîte mail. |

## 4. Ce qui ne sera pas fait

- Aucune fonction factice présentée comme finie.
- Aucun service en plus des 5 existants.
- Aucune clé dans le code du navigateur.
- Aucune voix du navigateur une fois le lot H livré.
- Aucune donnée personnelle (nom, e-mail, téléphone, adresse) dans les prompts : le « contexte » envoyé à l'IA garde les expériences et les compétences, sans l'identité.

## 5. Lot H : où on en est (05/12/2026)

| Partie | État |
|---|---|
| Test du micro avant l'appel | Fait : niveau du son, choix du micro, une phrase à lire, ce qui est compris s'écrit en direct, un verdict clair, « Réécouter ma voix ». |
| Qui écoute | Gemini par défaut, sans choix ni mention à l'écran (décision du 05/12/2026). La voix nextrole prend le relais sans un mot si Gemini ne répond pas (4 s sans son), et pour les fuseaux horaires européens (offre gratuite interdite en Europe). La page Confidentialité nomme Google, qui reçoit la voix. |
| Arabe | Le candidat choisit la derja tunisienne (`tn`, proposée en premier) ou l'arabe standard (`ar`). Gemini attend de l'arabe tunisien (`ar-TN`, pour les deux : sans langue, il devinait de l'italien ; avec le français en plus, il perdait la fin des réponses après une pause) et sa voix parle en `ar-TN` ou `ar-XA`. La voix nextrole de secours lit moins bien la derja. |
| Écrire ce qui est dit | Gemini (`gemini-3.5-transcribe-live`), jeton éphémère donné par le service ai : la clé ne quitte jamais le serveur. L'écoute est coupée à chaque pause d'une seconde (`SPLIT`, `core/live-ear.ts`) : d'un seul bloc avec des pauses, Google perdait la fin des réponses, en français comme en arabe. |
| La voix de l'IA | Gemini (`gemini-4-live`), conduite par des consignes écrites : une phrase sur la réponse, puis la question suivante. Si Google ne répond pas : la voix nextrole prend le relais. |
| Fin de réponse | Les mêmes règles qu'avant (`core/turn.ts`) : jamais de coupure, petit signal à 2 et 3 minutes. L'IA parle 3,3 s après le dernier mot d'une réponse complète (mesuré). |
| Couper la parole à l'IA | Seulement une voix humaine (demande du 05/12/2026 : l'IA s'arrêtait alors que personne ne parlait). Un son fort pendant que l'IA parle est d'abord écrit par Gemini (`Watch`, `core/live-ear.ts`) ; l'IA s'arrête seulement si au moins deux mots ne sont pas les siens, ni « oui », « d'accord ». Sa propre voix renvoyée par le haut-parleur, une porte, un clavier ne l'arrêtent plus. Ces mots deviennent le début de la réponse, sans ceux de l'IA. L'IA s'arrête environ une seconde après le début de la phrase, au lieu de 0,4 s. Les mots de la question sont connus d'avance : un retard du texte de Gemini ne compte plus comme une voix. Gemini écrit la première voix qu'il entend : quand l'écho de l'IA passe en premier, un son 1,6 fois plus fort que d'habitude pendant 0,3 s (quelqu'un près du micro) relance l'écriture sur cette voix ; une réponse qui commence sous l'écho garde sa dernière seconde de son. Limite : avec un haut-parleur très fort (écho aussi fort que la voix), la personne peut ne pas être entendue ; le bouton « J'ai encore quelque chose à dire » ou un casque règlent ça. Avec l'écoute nextrole de secours (Whisper), la règle reste le niveau du son. |
| Whisper (voix nextrole) | Phrase d'exemple retirée (Whisper la recopiait), morceaux plus longs, mots douteux jamais réutilisés. Mots faux : 21 % → 4 % (voix claire), 42 % → 12 % (pièce bruyante). |
| Reste | Essai avec un vrai micro et un haut-parleur. Avant l'ouverture au public : activer la facturation Google (environ 0,02 $ la minute), sinon Google peut lire et garder les échanges. |
