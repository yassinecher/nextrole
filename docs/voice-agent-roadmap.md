# Agent vocal de nextrole : feuille de route

Écrite le 5 décembre 2026. Les durées sont des estimations pour une personne.

## En bref

| Question | Réponse |
|---|---|
| Faut-il notre propre modèle ? | Pas pour l’appel d’aujourd’hui : il assemble des modèles qui existent déjà. Oui pour la suite : comprendre la derja, répondre plus vite, apprendre de chaque appel. |
| Par quoi commencer ? | Le niveau 1 : un petit modèle scikit-learn qui sait si la personne a fini de parler. |
| Peut-il apprendre d’autres IA ? | Oui. Une grande IA à licence libre corrige des exemples, et notre petit modèle apprend d’elle. |

## Niveau 0 : ce qui est en ligne

Depuis le 5 décembre, **Gemini, de Google**, écoute et parle par défaut, sans choix à l’écran : Gemini écrit ce qui est dit (0,5 s) et parle (première syllabe 0,4 à 0,8 s après la consigne) ; l’IA parle 3,3 s après le dernier mot d’une réponse complète, dont 2,6 s d’attente voulue pour ne jamais couper. Quand Gemini ne répond pas, et en Europe, la voix **nextrole** prend le relais sans un mot, et tout reste sur notre serveur :

| Étape de l’appel | Ce qui travaille | Temps mesuré |
|---|---|---|
| Entendre qu’on parle | Silero VAD, un petit réseau de neurones, sur notre serveur | moins de 0,1 s |
| Écrire ce qui est dit | Whisper small, sur notre serveur | 0,6 s pour une phrase courte, 1,8 s pour 8 s de voix |
| Savoir si la réponse est finie | Les derniers mots, puis la lecture par l’IA (NVIDIA) | 0,6 s |
| Écrire la question suivante | L’IA (NVIDIA), à partir de la réponse | 1,5 s, pendant qu’elle parle |
| Corriger la réponse | L’IA (NVIDIA), pendant l’appel | 2 à 4 s |
| Parler | Voix Azure | prête d’avance |

En tout, l’IA parle 1,6 s après votre dernier mot quand la fin est claire, et 5,5 s quand elle n’en est pas sûre. Mesuré avec une voix de test, pas encore avec un vrai micro.

Ce qui limite encore l’appel, et le niveau qui s’en occupe :

| Limite | Niveau |
|---|---|
| Parfois l’IA n’est pas sûre que vous avez fini, et elle attend | 1 et 2 |
| « zéro client » écrit « Zerokian » dans une phrase très courte | 3 |
| La derja : pas encore essayée avec de vraies voix | 3 |

Le code : `web/src/app/core/ear.ts` (écouter), `web/src/app/core/turn.ts` (à qui le tour), `deploy/helm/service/files/whisper/server.py` (écrire la voix), `PracticeService.listen` (comprendre).

## Les cinq niveaux

| Niveau | Ce que le candidat remarque | Outils Python | Données | Matériel | Durée |
|---|---|---|---|---|---|
| 1. A-t-il fini ? | L’IA répond plus vite, sans couper | scikit-learn, pandas | Des pauses, corrigées par une IA | Ce PC | 1 semaine |
| 2. Écouter aussi le ton | Un « euh… » qui traîne est compris | PyTorch, ONNX, Smart Turn | Celles de Smart Turn, puis des pauses en derja | Ce PC ; un GPU gratuit pour entraîner | 1 à 2 semaines |
| 3. Comprendre la derja | Derja, français et anglais mélangés sont bien écrits | transformers, peft (LoRA), jiwer, CTranslate2 | LinTO : 93 h de parole tunisienne | GPU gratuit (Kaggle, environ 30 h par semaine) | 3 semaines |
| 4. Un recruteur à nous | Des questions et des corrections plus justes | transformers, trl, peft | Des réponses d’IA libres, choisies par des coachs | GPU loué, 16 à 24 Go | 1 à 2 mois |
| 5. Conversation continue | L’IA répond en moins d’une seconde | Pipecat ou LiveKit Agents (WebRTC) | Les mêmes | GPU allumé tout le temps | 2 mois |

Chaque niveau se termine par une comparaison avec l’ancien, sur des appels jamais vus pendant l’apprentissage. S’il n’est pas meilleur, on garde l’ancien.

| Niveau | Il est fini quand |
|---|---|
| 1 | moins de 2 % des réponses sont coupées, et l’IA parle en moins de 2 s |
| 2 | il se trompe moins que le niveau 1 sur 200 vraies pauses |
| 3 | il fait un tiers d’erreurs de mots en moins sur 100 phrases en derja |
| 4 | des coachs préfèrent ses corrections dans 6 cas sur 10, sans savoir laquelle est la sienne |
| 5 | neuf réponses sur dix commencent en moins d’une seconde |

## Le niveau 1, concrètement

Une ligne par pause : les derniers mots, le nombre de mots, la durée du silence, et si la personne avait fini.

```python
import pandas as pd
from sklearn.compose import make_column_transformer
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import GroupKFold, cross_val_predict
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler

# Une ligne par pause : appel, fin (les 6 derniers mots), mots, silence_ms, fini (1 ou 0)
pauses = pd.read_csv("pauses.csv")
modele = make_pipeline(
    make_column_transformer(
        (TfidfVectorizer(analyzer="char_wb", ngram_range=(2, 5), min_df=2), "fin"),
        (StandardScaler(), ["mots", "silence_ms"])),
    LogisticRegression(C=3, class_weight="balanced"))
sur = cross_val_predict(modele, pauses, pauses.fini, groups=pauses.appel, cv=GroupKFold(5), method="predict_proba")[:, 1]

for seuil in (0.5, 0.7, 0.9):
    coupe = ((sur >= seuil) & (pauses.fini == 0)).mean()
    attend = ((sur < seuil) & (pauses.fini == 1)).mean()
    print(f"seuil {seuil} : coupe trop tôt {coupe:.1%}, attend pour rien {attend:.1%}")
```

Ce code a été lancé sur des phrases inventées : il marche, mais ses chiffres ne disent encore rien de la qualité. `GroupKFold` garde un appel entier d’un seul côté, sinon le modèle triche.

Les vraies réponses viennent toutes seules pendant les appels :

| Signal | Ce qu’il apprend au modèle |
|---|---|
| « J’ai fini de répondre » | la pause d’avant était la fin |
| « J’ai encore quelque chose à dire », ou la personne reparle | l’IA a parlé trop tôt |
| La personne reprend après un silence | ce n’était pas la fin |

## Apprendre d’autres IA

1. Le professeur, une grande IA à licence libre, lit des milliers de pauses et dit « fini » ou « pas fini ».
2. On garde les cas où deux professeurs sont d’accord, et on en vérifie 200 à la main.
3. L’élève, notre petit modèle, apprend ces réponses.
4. Il sert d’abord un appel sur dix, puis tous si les chiffres sont meilleurs. Sinon, retour à l’ancien.
5. On recommence chaque mois avec les nouvelles pauses.

| Professeur | A-t-on le droit d’apprendre de ses réponses ? |
|---|---|
| DeepSeek-R1 (licence MIT) | Oui, sa licence le dit |
| Qwen3 (licence Apache 2.0) | Oui |
| Gemini | Non pour un modèle concurrent |
| API gratuite NVIDIA | À vérifier : elle semble prévue pour les essais, pas pour un site ouvert au public |

## Les données des candidats

| Règle | Aujourd’hui | Pour apprendre |
|---|---|---|
| Le son | Jamais gardé | Seulement pour des volontaires, avec un accord à part |
| Le texte | Gardé pour le rapport du candidat | Les derniers mots seulement, sans nom |
| Les nombres (silence, mots) | Gardés avec la réponse | Suffisent pour commencer |
| La loi tunisienne (2004-63) | Déclaration à l’INPDP | La déclaration doit citer ce nouvel usage |

## Ce qu’il faut décider

| Décision | Pour quel niveau | Coût |
|---|---|---|
| Demander aux candidats l’accord d’apprendre de leurs pauses | 1 | rien |
| Télécharger Smart Turn v3.2 | 2 | 8 Mo, gratuit |
| Télécharger les données LinTO | 3 | gratuites, 93 h de son |
| Créer une clé Google AI Studio pour essayer Gemini Live | 5, sans GPU | gratuit, mais Google peut lire ce qui est dit : seulement avec des voix de test |
| Louer un GPU | 4 et 5 | à chiffrer le moment venu |

## Sources

- [Smart Turn](https://github.com/pipecat-ai/smart-turn) : licence BSD-2, 23 langues dont le français et l’arabe, 8 Mo sur processeur.
- [Silero VAD](https://github.com/snakers4/silero-vad) : licence MIT.
- [Données LinTO en tunisien](https://huggingface.co/datasets/linagora/linto-dataset-audio-ar-tn) : licence CC BY 4.0. Le [modèle LinTO](https://huggingface.co/linagora/linto-asr-ar-tn-0.1) (Apache 2.0) a aussi appris sur TARIC, dont les données sont réservées à un usage non commercial.
- [Voxtral Realtime](https://huggingface.co/mistralai/Voxtral-Mini-4B-Realtime-2602) (Apache 2.0, français et arabe, GPU de 16 Go) et [Kyutai STT](https://huggingface.co/kyutai/stt-1b-en_fr) (CC BY 4.0, français et anglais) écrivent la voix en continu.
- [Qwen3-Omni](https://github.com/QwenLM/Qwen3-Omni) (Apache 2.0) : écoute l’arabe et le français, parle français mais pas arabe.
- [Conditions de l’API Gemini](https://ai.google.dev/gemini-api/terms) : l’offre gratuite sert à améliorer les produits de Google, et l’API ne sert pas à créer un modèle concurrent.
- [DeepSeek-R1](https://huggingface.co/deepseek-ai/DeepSeek-R1) : la licence permet la distillation.
- [Essais de l’API NVIDIA](https://forums.developer.nvidia.com/t/clarification-on-trial-api-use/334275) : discussion du forum NVIDIA, pas le texte officiel.
- [Loi 2004-63](https://www.ins.tn/sites/default/files/2020-04/Loi%2063-2004%20Fr.pdf) sur les données personnelles.
