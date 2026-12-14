# nextrole · Architecture

Microservices sur Kubernetes, intégration et déploiement continus avec Jenkins.
Version 3, 24 nov. 2026 : **5 services au maximum**, chacun avec un nom clair, et **Kubernetes partout**.
Statut : **proposition à valider avant le code**.

Le canvas (68 écrans) reste la référence pour les écrans :
https://claude.ai/artifact/HPQfmyTeLVdBCunWzRUYc8

---

## 1. En bref

| Sujet | Choix |
|---|---|
| Services | **5** : `gateway`, `account`, `ai`, `coach`, `career`. Pas un de plus sans votre accord |
| Langages | Java 21 + Spring Boot 4 pour les 5 services. Dans `ai`, la transcription tourne en Python. Dans `career`, le moteur de CV et la recherche approfondie tournent en Node (code repris de career-platform) |
| Interface | `web`, Angular 22.3 : des fichiers statiques servis par nginx, pas un service. Les pages publiques sont pré-rendues |
| Kubernetes | Partout. Sur ce PC : le Kubernetes de Docker Desktop. Sur les serveurs : k3s (staging, production). Tout est déployé avec Helm |
| Entrée | Une seule : Traefik (TLS), puis `gateway` pour `/api/...` |
| Échanges | REST via la passerelle. Entre services : 5 appels REST et 8 événements RabbitMQ |
| Données | PostgreSQL 17 géré par l’opérateur CloudNativePG : une base par service ; chaque utilisateur ne voit que ses lignes (RLS). Garage (stockage S3) pour les enregistrements et les PDF |
| Sécurité | Cookie de session HttpOnly côté navigateur ; jeton interne signé de 5 minutes entre services |
| CI/CD | Jenkins dans le cluster : chaque build tourne dans un pod jetable ; images Jib ; déploiement Helm |
| IA | NVIDIA gratuit par défaut. `ai` est la seule sortie vers les fournisseurs d’IA |
| Paiement | Konnect, en sandbox (compte démo) jusqu’à validation |

---

## 2. Les 5 services

| Service | Nom | Ce qu’il fait | Écrans du canvas |
|---|---|---|---|
| `gateway` | Passerelle | Entrée unique de l’API : routes, cookie → jeton interne, CSRF, limites de débit, identifiant de trace | — |
| `account` | Compte et paiements | Comptes, rôles, connexion, sessions, codes par e-mail. Notifications, e-mails de nextrole (Brevo) et support. Paiements Konnect : pass, séances de coach, revenus des coachs. Journal (audit) et admin des comptes | 08, 08b, 16, 17, 20, 21, 45 |
| `ai` | Modèles d’IA | Accès aux modèles : fournisseurs, clés chiffrées, chaîne de modèles par tâche, budget, retrait des données personnelles. Transcription hors ligne des enregistrements (faster-whisper) | 18 |
| `coach` | Coach | Les menus « Coach » et « Messages », et l’espace coach. Salle d’entraînement : séances, réponses, débit, mots parasites, silences, avis, rapports, progrès. Coachs : devenir coach, profils, réservations, exercices préparés avec l’IA, banque de questions, séances en visio, programmes, agenda, avis, messages | 03, 14, 15, 34 à 37, 40 à 44, 46 à 49, 52 à 57, 59, M3 |
| `career` | Carrière | Premier échange avec l’IA (entretien de départ), profil, compétences, CV et versions, CV par offre, lettres, offres, candidatures, relances, préparation d’un entretien, recherche approfondie | 02, 05 à 07, 09 à 13, 19, 22 à 33, 50, 51, M2, M4 |

Hors services : `web` affiche aussi les pages publiques (38, 39, 58) et les éléments communs
(S1, fondations, barres). Trois écrans réunissent les données de plusieurs services dans le
navigateur : l’accueil (01, M1), la préparation d’un entretien (32 : `career`, plus
l’entraînement sur l’offre venant de `coach`) et la vue d’ensemble de l’admin (04).

Pourquoi ce découpage :

- **Un service par grande partie de l’application.** `coach` réunit l’entraînement avec l’IA et
  les coachs, comme le menu « Coach » et le « Pass Coach ». Un exercice préparé par un coach va
  de l’écran S59 au rapport S15 sans quitter ce service.
- **L’argent et l’identité sont dans `account`.** Ce sont les données que l’admin contrôle et
  que le journal doit suivre.
- **Les documents du candidat sont dans `career`.** Profil, CV, offres et candidatures se lisent
  et s’écrivent ensemble.
- **Tout ce qui touche à un modèle d’IA passe par `ai`**, y compris la transcription, qui demande
  beaucoup de calcul : Kubernetes peut lancer plus de pods `ai` sans toucher au reste.
- **Une seule porte d’entrée**, `gateway`, pour la sécurité.

Règles :

- Un service ne lit jamais la base d’un autre. Il appelle son API ou écoute ses événements.
- L’administration n’est pas un service : chaque service a ses routes `/admin/...`, réservées au
  rôle admin.
- Une nouvelle fonction entre dans l’un des 5 services. Un 6e service seulement avec votre accord.

---

## 3. Vue d’ensemble

```mermaid
flowchart TB
  user([Navigateur : candidat, coach, admin])
  ext[NVIDIA · Konnect]

  subgraph k8s [Cluster Kubernetes]
    ingress[Traefik · TLS]
    web[web · Angular · nginx]
    gw[gateway]
    acc[account]
    ai[ai]
    co[coach]
    car[career]
    pg[(PostgreSQL 17 · CloudNativePG)]
    mq[[RabbitMQ]]
    s3[(Garage · S3)]
  end

  user --> ingress
  ingress --> web
  ingress --> gw
  gw --> acc
  gw --> ai
  gw --> co
  gw --> car
  co --> ai
  car --> ai
  co --> car
  co --> acc
  acc --> ext
  ai --> ext
  acc --> pg
  ai --> pg
  co --> pg
  car --> pg
  acc --- mq
  ai --- mq
  co --- mq
  car --- mq
  co --> s3
  ai --> s3
  car --> s3
```

---

## 4. Comment les services se parlent

**Appels REST (la réponse est attendue tout de suite)**

| Appel | Pourquoi |
|---|---|
| `gateway` → `account` | vérifier la session (gardée 30 secondes en mémoire) |
| `coach` → `ai` | questions d’un exercice, avis sur une réponse |
| `career` → `ai` | entretien de départ, CV, CV par offre, lettre |
| `coach` → `career` | l’offre choisie par le candidat (titre, entreprise, texte), copiée dans la séance |
| `coach` → `account` | noms affichés des clients ; rôle coach après validation (S57) ; commande d’une séance, puis versement ou remboursement en cas de litige. Le prix vient de `coach`, jamais du navigateur |
| `career` → `account` | noms affichés ; pour les « Candidatures automatiques » : l’état du Gmail de la personne, l’envoi d’un e-mail depuis ce Gmail, et un jeton de 5 minutes pour appeler `ai` en son nom |

Chaque appel passe par le nom du service dans Kubernetes (`http://account`, `http://ai`…), avec un
délai maximal, des nouvelles tentatives espacées et un disjoncteur (Resilience4j).

**Événements (RabbitMQ)**

| Événement | Émis par | Lu par | Effet |
|---|---|---|---|
| `UserDisabled`, `UserDeleted` | account | ai, coach, career | compte désactivé : profil de coach masqué ; compte supprimé : ses données sont effacées partout |
| `PassActivated` | account | coach | entraînement illimité jusqu’à la date de fin |
| `CoachSessionPaid` | account | coach | la séance réservée est confirmée |
| `RecordingUploaded` | coach | ai | transcription |
| `TranscriptReady`, `TranscriptFailed` | ai | coach | débit, mots parasites, silences, puis avis de l’IA |
| `AuditEntry` | tous | account | une ligne dans le journal (S21) |

- Outbox : l’événement est écrit dans la base du service dans la même transaction que la donnée,
  puis publié (registre d’événements Spring Modulith + `spring-modulith-events-amqp`). Rien ne se
  perd si RabbitMQ est arrêté.
- Un événement déjà traité est ignoré (table `inbox`). Une file des erreurs garde ceux qui échouent.
- Les événements portent des identifiants, jamais un nom, un e-mail ou un téléphone.
- Pas d’événement à l’inscription : `coach` et `career` créent leurs données à la première visite.

---

## 5. Parcours principaux

### 5.1 Exercice préparé avec l’IA (S59 → S14 → S03 → S15 → S42)

```mermaid
sequenceDiagram
  actor Coach
  actor Candidat
  participant GW as gateway
  participant CO as coach
  participant AI as ai
  participant MQ as RabbitMQ
  participant S3 as Garage (S3)

  Coach->>GW: Proposer des questions (S59)
  GW->>CO: requête + jeton interne
  CO->>AI: questions : offre, notes du coach, points faibles (sans nom)
  AI-->>CO: questions JSON (chaîne de modèles NVIDIA)
  CO-->>Coach: questions à relire, modifier, compléter
  Coach->>CO: Envoyer à Youssef
  Note over CO: l’exercice apparaît dans la salle de Youssef (S14), même service
  Candidat->>CO: commence et répond (S03)
  Candidat->>S3: envoie l’enregistrement (URL signée)
  CO-)MQ: RecordingUploaded
  MQ-)AI: transcription hors ligne
  AI-)MQ: TranscriptReady
  MQ-)CO: débit, mots parasites, silences
  CO->>AI: avis sur le fond de la réponse
  CO-->>Candidat: rapport (S15)
  CO-->>Coach: résultats, si Youssef partage ses progrès (S42)
```

### 5.2 Paiement d’un pass avec Konnect (sandbox)

```mermaid
sequenceDiagram
  actor Candidat
  participant ACC as account
  participant K as Konnect sandbox
  participant MQ as RabbitMQ

  Candidat->>ACC: Choisir le pass 30 jours (S17)
  ACC->>K: POST /payments/init-payment (39000 millimes, orderId, webhook)
  K-->>ACC: payUrl, paymentRef
  ACC-->>Candidat: redirection vers payUrl
  Candidat->>K: paie avec une carte de test
  K->>ACC: GET /webhook?payment_ref=...
  ACC->>K: GET /payments/{paymentRef}
  Note over ACC: statut completed, montant, devise TND, orderId : tout est vérifié
  ACC-)MQ: PassActivated (une seule fois par commande)
  ACC-->>Candidat: page résultat, bouton « Vérifier le paiement »
```

### 5.3 Les e-mails

| Courrier | Chemin | Arrive chez |
|---|---|---|
| Code, notification, réponse du support | `account` → Brevo, depuis `NOTIFY_EMAIL_FROM` | la personne |
| Aide, bug (page « Aide ») | `account` → Brevo → `SUPPORT_EMAIL` | l’équipe, objet `[Aide]` ou `[Bug]` |
| Coachs et partenariats (page « Aide », « Devenir coach ») | `account` → Brevo → `CONTACT_EMAIL` | l’équipe, objet `[Coachs]` ou `[Partenariat]` |
| E-mail écrit directement à ces deux adresses | ImprovMX (MX du domaine) → boîte de l’équipe | l’équipe |
| Candidatures automatiques | `career` → `account` → API Gmail, depuis l’adresse de la personne | le recruteur |

- Chaque demande reste aussi dans Administration → Support, avec une notification aux admins.
  Répondre depuis cette page envoie la réponse à la personne ; répondre à l’e-mail aussi
  (`Reply-To` = la personne).
- Un visiteur ne reçoit jamais d’e-mail automatique : le formulaire ne peut pas servir à écrire à
  quelqu’un d’autre.
- Limite du jour (`NOTIFY_DAILY_LIMIT`, 300 avec l’offre gratuite de Brevo) : les notifications en
  prennent deux tiers au plus et les copies à l’équipe un cinquième, pour que les codes gardent
  toujours de la place. Au-delà, notifications et copies partent le lendemain à 7 h 30.
- Sans fournisseur (`log`, par défaut sur ce PC), rien ne part et un compte s’ouvre sans code.

---

## 6. Données

| Service | Base et fichiers | Données personnelles | Durée de conservation |
|---|---|---|---|
| `account` | base account | e-mail, nom affiché, hachage du mot de passe, commandes, pass (aucune carte) ; accès Gmail chiffré et liste des e-mails partis (destinataire, objet) ; demandes de support ; journal | tant que le compte existe ; compte jamais confirmé : 7 jours ; code : 10 minutes ; demande d’un visiteur : 12 mois ; paiements : durée légale ; journal : 12 mois |
| `coach` | base coach, Garage | séances, transcriptions, avis, notes privées du coach, messages, profils de coach ; enregistrements audio et vidéo | enregistrements : 30 jours ; le reste tant que le compte existe |
| `career` | base career, Garage | profil, CV, offres, candidatures ; PDF des CV ; réglages et lettres des « Candidatures automatiques » | tant que le compte existe |
| `ai` | base ai | aucune : l’usage est noté sans le texte des prompts ; l’audio est lu puis oublié | usage : 12 mois |
| `gateway` | aucune | aucune | — |

- Un seul cluster PostgreSQL 17, géré par l’opérateur CloudNativePG. Chaque service a sa base et
  deux rôles : le propriétaire (migrations Flyway) et le rôle applicatif sans BYPASSRLS. En
  production : 3 instances, avec bascule automatique si un nœud tombe. Un service lourd pourra
  avoir son propre cluster plus tard, sans changer son code.
- RLS : chaque connexion porte `app.user_id` et `app.role` ; les politiques de Postgres filtrent
  les lignes, quel que soit le code.
- Garage : compartiments privés, URL signées de 10 minutes, suppression automatique des
  enregistrements après 30 jours ; 3 copies en production ; disques chiffrés sur les serveurs.
- Sauvegardes : CloudNativePG sauvegarde la base chaque nuit et garde les journaux en continu, dans
  un stockage S3 hors du cluster ; restauration testée chaque mois.
- Redis n’est pas nécessaire au départ ; il viendra quand il y aura plusieurs passerelles.

---

## 7. Sécurité

| Sujet | Mesure |
|---|---|
| Session du navigateur | Cookie `nr_session` HttpOnly, Secure, SameSite=Lax ; la base garde seulement son SHA-256 ; 30 jours |
| Entre services | La passerelle échange le cookie contre un jeton signé (JWT ES256) de 5 minutes, une audience par service ; chaque service le vérifie avec la clé publique d’`account` (JWKS). Aucun jeton dans le navigateur, rien dans localStorage |
| CSRF | À la passerelle : l’origine de la requête (`Origin`, `Sec-Fetch-Site`) et le couple cookie `XSRF-TOKEN` / en-tête `X-XSRF-TOKEN` |
| Rôles | candidat, coach, admin : contrôlés dans chaque service et par la RLS en base |
| Mots de passe | Argon2id, 10 caractères au moins, limites de débit sur la connexion et l’inscription |
| Codes par e-mail | Inscription et mot de passe oublié : 6 chiffres, 10 minutes, 5 essais, un envoi par minute, 5 par heure, 10 par jour ; la base garde un hachage salé. Un nouveau compte s’ouvre avec le mot de passe ET le code : s’inscrire avec l’adresse d’un autre ne donne rien. « Mot de passe oublié » répond pareil avec ou sans compte |
| Secrets | Jamais en clair dans git. Sur ce PC : créés depuis `.env` par un script. Sur les serveurs : Sealed Secrets (chiffrés dans git, déchiffrés seulement dans le cluster). Clés IA chiffrées AES-256-GCM |
| Réseau | Seul Traefik est exposé. NetworkPolicies : tout est fermé par défaut, seuls les appels de la section 4 sont ouverts (vérifié sur k3s en staging) |
| Pods | Utilisateur non root, système de fichiers en lecture seule, aucun privilège (niveau « restricted » de Kubernetes) |
| IA | Une seule sortie (`ai`) ; noms, e-mails, téléphones et liens retirés des prompts ; un fournisseur payant seulement après accord |
| Gmail | Un seul droit demandé à Google, `gmail.send` : envoyer, jamais lire. Jeton chiffré AES-256-GCM et lié à la personne, retiré chez Google à la déconnexion et à la fermeture du compte. 20 e-mails par jour au plus. Chaque e-mail est relu par la personne, sauf si elle choisit l’envoi automatique |
| Vidéo | Analyse dans le navigateur (MediaPipe) : cadrage, lumière, regard caméra. Jamais les émotions ni l’apparence (AI Act, art. 5(1)(f)) |
| Données personnelles | Loi organique tunisienne n° 2004-63 (INPDP) ; RGPD pour les candidats en Europe ; export et suppression du compte |
| Paiements | Statut toujours revérifié côté serveur, attribution une seule fois par commande, aucune carte ne passe par nextrole |
| Chaîne logicielle | gitleaks (secrets), Trivy (dépendances et images), SBOM CycloneDX ; images signées (cosign) plus tard |

---

## 8. Jenkins : intégration et déploiement continus

**Mise en place**

- Jenkins LTS dans le cluster (espace de noms `ci`), installé par son chart Helm officiel
  (`scripts/jenkins-up.ps1`, valeurs dans `deploy/jenkins/values.yaml`) et configuré par fichier
  (Configuration as Code), jamais à la main. Le job multibranche `nextrole` vient de ce fichier.
- Chaque build tourne dans un pod jetable, dans un seul conteneur : l’image
  `nextrole.local/jenkins-agent` (agent Jenkins, JDK 21, Maven, Helm, git ; Node en phase 1).
  Jenkins lance les étapes des autres conteneurs d’un pod avec `kubectl exec`, qui ne marche pas
  dans le cluster de Docker Desktop. Le pod disparaît à la fin du build.
- Les étapes sont dans `deploy/jenkins/ci.sh`, lançables à la main dans le pod ; le Jenkinsfile
  les appelle.
- Testcontainers : sur ce PC, le pod de build utilise le Docker de Docker Desktop (socket monté,
  conteneurs joints par `host.docker.internal`) ; sur les serveurs, un conteneur Docker-in-Docker
  dans le pod.
- Images : Jib écrit une archive, `deploy/jenkins/LoadImage.java` la charge dans Docker par le
  socket (aucun client docker dans le pod).
- Le pod de build a le compte `deployer` : Helm dans l’espace de noms `nextrole`, rien d’autre.
  Jenkins ne tourne jamais dans le cluster de production : il y déploie avec un compte limité de
  la même façon.
- En attendant un dépôt distant, Jenkins lit le dépôt de ce PC (seulement `.git`, monté en lecture
  seule : il ne voit jamais `.env`) et regarde s’il y a du nouveau toutes les 2 minutes.
- Identifiants (registre d’images, kubeconfig, clé Konnect sandbox) dans le magasin de Jenkins.

**Le pipeline**

```mermaid
flowchart LR
  a[Checkout] --> b[Services modifiés]
  b --> c[Build et tests unitaires en parallèle]
  c --> d[Qualité et sécurité]
  d --> e[Tests d’intégration Testcontainers]
  e --> f[Images Jib]
  f --> g[Scan des images]
  g --> h[Déploiement Helm]
  h --> i[Tests de bout en bout Playwright]
  i --> j{Validation}
  j --> k[Production]
```

| Étape | Outil | Bloque si |
|---|---|---|
| Services modifiés | `git diff` depuis le dernier build réussi de la branche (tous au premier build) ; `libs/`, `pom.xml`, le chart commun ou `deploy/jenkins/` modifiés = tous les services | — |
| Build et tests unitaires | Maven (`mvn -B verify`), npm (`npm ci`, tests, build), pytest pour la transcription | un test échoue |
| Qualité et sécurité | ESLint, gitleaks, Trivy (fichiers), SonarQube en option | secret trouvé, faille critique |
| Tests d’intégration | Testcontainers : PostgreSQL, RabbitMQ, Garage | un test échoue |
| Images | Jib pour Java (sans Dockerfile), Dockerfile pour web ; étiquette = SHA court du commit. Sur ce PC, archive Jib chargée dans le Docker de Docker Desktop ; sinon dans le registre privé | — |
| Scan des images | Trivy | faille critique |
| Déploiement | `helm upgrade --install` des services modifiés : sur ce PC jusqu’à la phase 6, puis en staging | déploiement en échec |
| Bout en bout | Playwright : connexion, exercice IA (IA simulée), paiement sandbox | un parcours échoue |
| Production | validation dans Jenkins, puis Helm ; retour arrière = `helm rollback` | refus |

| Événement git | Ce qui tourne |
|---|---|
| Pull request | jusqu’aux tests d’intégration |
| Fusion dans `main` | tout, jusqu’au déploiement et aux tests de bout en bout |
| Étiquette `v*` | production, après validation |

En phase 0 : services modifiés, build et tests (Testcontainers compris), images, déploiement sur
ce PC. Les scans arrivent quand leurs outils sont acceptés, Playwright avec `web` (phase 1), la
production en phase 6.

Le Jenkinsfile (abrégé) :

```groovy
pipeline {
  agent { label 'nextrole-build' }   // un pod jetable, un seul conteneur
  options { disableConcurrentBuilds(); timeout(time: 40, unit: 'MINUTES'); timestamps() }
  stages {
    stage('Changes') {               // depuis le dernier build réussi ; tous au premier
      steps { script { env.SERVICES = sh(returnStdout: true,
        script: "bash deploy/jenkins/ci.sh changed ${env.GIT_PREVIOUS_SUCCESSFUL_COMMIT ?: ''}").trim() } }
    }
    stage('Build and test') {        // mvn verify, puis images Jib chargées dans Docker
      when { expression { return env.SERVICES ? true : false } }
      steps { sh 'bash deploy/jenkins/ci.sh build $SERVICES' }
    }
    stage('Deploy') {                // helm upgrade --install --wait, service par service
      when { allOf { branch 'main'; expression { return env.SERVICES ? true : false } } }
      steps { sh 'bash deploy/jenkins/ci.sh deploy $SERVICES' }
    }
    // Phase 6 : stage('Production') sur les étiquettes v*, après validation (input)
  }
}
```

---

## 9. Kubernetes et environnements

**Dans le cluster**

| Élément | Dans Kubernetes |
|---|---|
| Chaque service | Deployment + Service + ConfigMap + Secret ; sondes Actuator (`liveness`, `readiness`) ; mémoire limitée à 512 Mo ; en production, 2 pods au moins, plus avec l’autoscaler (HPA) |
| `web` | Deployment nginx avec les fichiers Angular |
| Entrée | Traefik : `/` → `web`, `/api` → `gateway`. TLS Let’s Encrypt (cert-manager) sur les serveurs. Sur ce PC : http://localhost:3400 (API) et http://jenkins.localhost:3400 (Jenkins). Docker Desktop ouvre ce port sur toutes les interfaces du PC : le pare-feu Windows doit le fermer au réseau local |
| PostgreSQL | opérateur CloudNativePG : un cluster PostgreSQL 17 (image 17.12 minimal), une base et deux rôles par service |
| RabbitMQ | opérateur RabbitMQ (`RabbitmqCluster`) ; 3 nœuds en production. Installé en phase 1 : rien ne l’utilise en phase 0 |
| Fichiers | Garage (S3) ; 3 copies en production |
| Espaces de noms | `nextrole` (les 5 services, `web`), `data` (PostgreSQL, RabbitMQ, Garage), `ci` (Jenkins), `traefik`, `cnpg-system` (opérateur). Niveau « restricted » partout sauf `ci` (les pods de build montent le socket Docker) |
| Déploiement | Helm : un chart commun (`deploy/helm/service`) et une release par service, avec ses valeurs (`values/<service>.yaml`, puis `values/local/`, `staging/`, `production/`). Sur ce PC, les images `nextrole.local/<service>:<sha>` sont construites dans le Docker de Docker Desktop (`pullPolicy: Never`, aucun registre) |

**Environnements**

| Environnement | Où | Paiement | IA |
|---|---|---|---|
| Local | ce PC : Kubernetes de Docker Desktop, type kubeadm (1 nœud) ; bases `*_test` pour les tests | Konnect sandbox | NVIDIA gratuit |
| CI | pods de build Jenkins, Testcontainers | Konnect simulé | IA simulée |
| Staging | un VPS, k3s | Konnect sandbox | NVIDIA gratuit |
| Production | k3s sur 3 serveurs, ou Kubernetes géré | Konnect réel, après validation | selon le choix de l’admin |

Sur ce PC (15,7 Go de mémoire, 8 cœurs), Docker reçoit environ la moitié de la mémoire. C’est
assez si chaque service reste sous 512 Mo et si l’observabilité reste éteinte en local.

---

## 10. Observabilité

À partir de la phase 6 (sur ce PC, seulement si besoin).

| Quoi | Outil |
|---|---|
| Traces | OpenTelemetry : la passerelle crée l’identifiant de trace, il suit les requêtes et les événements |
| Mesures | Micrometer → Prometheus → Grafana (chart kube-prometheus-stack) : temps de réponse, erreurs, files RabbitMQ, usage IA, paiements |
| Journaux | JSON → Loki ; aucune donnée personnelle dans les journaux |
| Alertes | Alertmanager : taux d’erreur, file bloquée, budget IA, paiements en échec |
| Santé | sondes Actuator `liveness` et `readiness`, lues par Kubernetes |

---

## 11. Organisation du dépôt

Un seul dépôt git (monorepo) :

```
nextrole/
  web/                    Angular 22.3
  services/
    gateway/              Spring Cloud Gateway
    account/              comptes, paiements, journal
    ai/                   modèles d’IA + transcription Python (faster-whisper)
    coach/                salle d’entraînement + coachs + messages
    career/               profil, CV, offres, candidatures + worker Node
  libs/
    platform-starter/     jeton interne, RLS, format des erreurs, outbox → RabbitMQ, inbox, traces
    contracts/            OpenAPI de chaque service, schémas JSON des événements
  deploy/
    helm/                 le chart commun des services, leurs valeurs par environnement
    cluster/              espaces de noms, Traefik, CloudNativePG, PostgreSQL (puis RabbitMQ, Garage)
    jenkins/              valeurs du chart Jenkins (Configuration as Code), image de l’agent, étapes du build (ci.sh)
  scripts/                préparer le cluster local et Jenkins, créer les secrets depuis .env, déployer, vérifier
  Jenkinsfile
  docs/
    architecture.md
    adr/                  une page par décision importante
```

---

## 12. Ordre de construction

| Phase | Ce qu’on construit | Fini quand |
|---|---|---|
| 0 Socle | dépôt ; cluster local (Traefik, CloudNativePG) ; platform-starter ; `gateway` et `account` (connexion, rôles) avec Helm ; Jenkins dans le cluster | connexion et rôles marchent dans le cluster ; Jenkins construit, teste et déploie |
| 1 | RabbitMQ ; `web` (pages publiques, connexion, inscription), `ai` (admin IA, S18), journal et comptes (S20, S21) | l’admin règle les clés et les chaînes ; le journal se remplit |
| 2 | `coach`, la transcription dans `ai`, Garage | un coach prépare un exercice avec l’IA, le candidat le fait, le coach voit le résultat |
| 3 | paiements dans `account` | un paiement sandbox va de bout en bout et active le pass |
| 4 | `career` : entretien de départ, profil, CV | les réponses du candidat deviennent un CV |
| 5 | `career` : offres, candidatures, recherche approfondie | les offres arrivent, chacune avec son CV et sa lettre |
| 6 | écrans admin restants (S04, S19) ; serveurs k3s, staging puis production avec Jenkins ; observabilité | déploiement en un clic depuis Jenkins |

---

## 13. Ce qui est repris

| Source | Devient |
|---|---|
| Canvas (68 écrans) | les écrans Angular |
| `Documents\nextrole\api` (squelette du 23 nov.) : RLS, cookie de session, CSRF, AES-GCM, journal, migrations | `libs/platform-starter`, `account`, `ai` |
| `docker-compose.yml` et `docker/initdb` du squelette | remplacés par le cluster local ; les rôles deviennent des rôles CloudNativePG |
| career-platform : mesures de la parole, filtre de l’avis, `transcribe.py` | `coach` et `ai` |
| career-platform : cv-engine, recherche approfondie | worker Node de `career` |

---

## 14. À décider

| Question | Proposition |
|---|---|
| Kubernetes sur ce PC | celui de Docker Desktop, type kubeadm : un seul nœud, il voit les images construites sur ce PC, et les builds Jenkins utilisent le même Docker. `kubectl exec` n’y marche pas (Kubernetes 1.36, Docker 29.6) : l’agent Jenkins tient donc dans un seul conteneur. Si Docker Desktop retire kubeadm : type kind, avec un petit registre d’images local et Docker-in-Docker pour les builds, comme sur les serveurs |
| Stockage S3 (phase 2) | Garage ; autre choix : SeaweedFS. MinIO est écarté : depuis le 23 oct. 2025, son édition libre n’est plus publiée en images et le projet est en maintenance |
| Hébergement du staging et de la production | un VPS avec k3s pour commencer |
| Dépôt distant (webhooks Jenkins) | GitHub ou GitLab, privé ; en attendant, Jenkins lit le dépôt local |
| Séances d’entraînement sans pass | nombre par mois à fixer (S17 promet « illimité » avec un pass) |
| Téléchargements de la phase 0 | Outil : Helm. Dans le cluster : les images du Kubernetes de Docker Desktop, Traefik, CloudNativePG et PostgreSQL 17, l’opérateur RabbitMQ et RabbitMQ 4 (reportés en phase 1), Jenkins LTS (JDK 21) avec ses extensions et ses images d’agent (inbound-agent, Maven avec JDK 21, Helm). Maven Central : Spring Cloud Gateway, Resilience4j, Spring AMQP, Spring Security OAuth2, Testcontainers, Jib. Tests : l’image testcontainers/ryuk |
| Téléchargements plus tard | Garage (phase 2), Node pour le build de `web` (phase 1), Playwright, cert-manager et Sealed Secrets (serveurs), Prometheus, Grafana, Loki |
