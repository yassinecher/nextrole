# Dossier pré-label Startup Act : nextrole

Préparé le 07/12/2026. Ce document est une base de travail : les règles viennent des pages officielles listées en bas, et le formulaire exact se vérifie sur le portail.

## 1. Les règles en bref

| Point | Règle |
|---|---|
| Qui peut déposer | Une personne physique qui n'a pas encore créé sa société. |
| Durée | Le pré-label est valable 6 mois. |
| Après le pré-label | Pour obtenir le label, il faut créer la société pendant ces 6 mois et respecter les conditions d'âge, de taille et d'indépendance. |
| Avantages | Le pré-label seul ne donne pas les avantages du Startup Act. Seul le label les donne. |
| Ce que le collège juge | Un modèle innovant et différencié, un grand marché, l'adéquation entre la solution et le marché, au minimum un POC qui marche, et une équipe capable de le réaliser. |
| Sessions | Une session ouvre le 1er de chaque mois. On a une semaine pour déposer. |
| Frais | 100 TND de frais de dossier. |
| Réponse | Sous 3 jours après que le dossier est complet. |
| Décision | 5 votes favorables : accordé. 5 défavorables : refusé, avec un nouveau dépôt possible après 6 mois. Sinon, un pitch de 15 minutes devant le collège. |
| Limite | Un seul dépôt tous les 6 mois. Il faut donc arriver prêt. |

**Conditions du label, pour la suite**
- La société a moins de 8 ans.
- Moins de 100 salariés.
- Bilan et chiffre d'affaires inférieurs à 15 MDT.
- Plus des 2/3 du capital détenus par des personnes physiques, des fonds d'investissement ou des startups étrangères.

## 2. Ce qu'il faut préparer

| # | Élément | État | À faire |
|---|---|---|---|
| 1 | Compte sur le portail startup | À faire | S'inscrire sur le portail (lien depuis startup.gov.tn). Remplir le formulaire avant le 1er du mois. |
| 2 | CIN et coordonnées du fondateur | Prêt | Garder une copie de la CIN. |
| 3 | POC qui marche | Prêt | Démo en ligne : https://thenextrole.tech |
| 4 | Vidéo de démo | Prête (40 s) | `docs/pitch-deck/media/nextrole-demo.mp4`, dans le deck. Un vrai enregistrement d’écran avec un compte rempli serait mieux. |
| 5 | Pitch deck (25 diapos) | Prêt | https://claude.ai/artifact/XMwtX2BYp9CRZTot7P2LEi : marché, services, Salle, coachs, BMC, cas d’étude, e-mail de partenariat, vidéo. |
| 6 | Textes du formulaire | Brouillon | Section 3, à adapter aux champs du portail. |
| 7 | CV du fondateur | Prêt | Le CV principal (2 pages) existe déjà. |
| 8 | Modèle économique | Brouillon | Gratuit / Pro / Premium en TND, déjà construits mais désactivés. |
| 9 | Équipe | À décider | Fondateur seul pour l'instant. Un associé (commercial ou RH) renforce le point « équipe capable ». |
| 10 | Preuves de traction | À faire | Utilisateurs de test, retours écrits, lettres d'intérêt d'écoles ou de partenaires. Seulement des chiffres réels. |
| 11 | 100 TND | À prévoir | Frais de dossier. |

## 3. Brouillons pour le formulaire

**Nom :** nextrole

**Problème.** En Tunisie, les jeunes diplômés cherchent un emploi sur beaucoup de sites à la fois. Ils envoient le même CV à toutes les offres. Ils arrivent en entretien sans s'être entraînés, et personne ne leur explique pourquoi ils ont été refusés.

**Solution.** nextrole est une plateforme de carrière avec l'IA :
- un moteur de recherche qui rassemble les offres des plateformes partenaires et les trie selon le profil du candidat ;
- un CV adapté à chaque offre, à partir du profil et des projets réels (GitHub) ;
- une Salle d'entraînement : un entretien vocal avec l'IA, en français, en anglais ou en derja, suivi d'un rapport et d'exercices sur les points faibles ;
- un suivi des candidatures, avec relances.

**Innovation.**
- L'entraînement oral à l'entretien, avec une IA en derja et en arabe.
- Le CV réécrit pour chaque offre à partir de preuves réelles.
- La recherche qui rassemble plusieurs sources au même endroit.

Tout fonctionne déjà en ligne, ce n'est pas une maquette.

**Marché.**
- Les diplômés et chercheurs d'emploi en Tunisie, puis au Maghreb et en Afrique francophone.
- Les candidats qui visent un emploi à l'étranger.
- Plus tard : les écoles et les centres de formation, en option.

Chiffres : chômage des diplômés 24,2 % (INS, T1 2026), chômage global 15,2 % (INS, fin 2025), environ 73 600 diplômés par an (ministère), environ 6 000 ingénieurs partent chaque année (Ordre des ingénieurs).

**Croissance (scalabilité).**
- C'est un logiciel en ligne : le coût par utilisateur est faible, et on ajoute un pays en ajoutant des sources d'offres et une langue.
- L'architecture tourne en microservices sur Kubernetes, conçue pour monter en charge.

**Modèle économique.**
- Freemium : un plan gratuit limité, puis Pro et Premium en abonnement en TND.
- Ensuite, des offres pour les écoles et les centres de formation.

**État d'avancement (POC).**
- La plateforme est en ligne : comptes, recherche d'offres, CV par offre, entretien vocal avec l'IA, rapports, administration.

**Équipe.**
- Yassine Cherni, ingénieur logiciel full-stack, diplômé d'ESPRIT en 2026. Il a conçu et développé la plateforme seul : Spring Boot, Angular, Kubernetes, IA.

## 4. Plan du pitch (15 min)

| Minutes | Diapo |
|---|---|
| 0–1 | Le problème, avec une histoire réelle de candidat |
| 1–2 | La solution en une phrase |
| 2–6 | Démo en direct (avec la vidéo en secours si le réseau tombe) |
| 6–7 | Ce qui est nouveau par rapport aux sites d'offres classiques |
| 7–8 | Le marché |
| 8–9 | Le modèle économique et les prix en TND |
| 9–10 | La traction : seulement des chiffres réels |
| 10–11 | Le plan sur 6 et 12 mois : création de la société, partenaires, lancement public |
| 11–12 | L'équipe et ce qui manque (recrutements) |
| 12–15 | Questions |

Questions probables du collège : comment l'IA est payée, les données personnelles (INPDP), la concurrence (LinkedIn, Tanitjobs), l'accès aux offres (partenariats).

## 5. Comment déposer, étape par étape

1. Préparer les éléments 1, 4, 5, 6 et 10 de la section 2.
2. Créer le compte sur le portail et remplir le formulaire. Le formulaire reste ouvert, on peut le préparer à l'avance.
3. Déposer dans la semaine qui suit le 1er du mois et payer les 100 TND.
4. Attendre la réponse (environ 3 jours après le dossier complet). Si le collège le demande, faire le pitch de 15 minutes.
5. Une fois le pré-label obtenu, créer la société dans les 6 mois. Une SUARL convient pour un fondateur seul.
6. Demander ensuite le label avec la société, pour avoir les avantages : impôt sur les sociétés exonéré, compte en devises, carte technologique jusqu'à 100 000 TND par an.

**Avant le dépôt, vérifier aussi sur startup.gov.tn :**
- le congé startup ;
- la bourse startup ;
- la prise en charge des cotisations CNSS.

Ces trois avantages n'apparaissent pas sur les pages lues.

## Sources

- https://startup.gov.tn/en/node/18
- https://support.startup.gov.tn/support/solutions/articles/73000565015
- https://startup.gov.tn/en/startup_act/benefits_to_Startups
- https://idaraty.tn/fr/procedures/obtenir-le-pre-label
- https://support.startup.gov.tn/support/solutions/articles/73000565049
