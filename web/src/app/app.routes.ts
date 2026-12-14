import { inject } from '@angular/core';
import { CanActivateFn, Router, Routes } from '@angular/router';
import { Auth, hasRole, publicPage, signedIn, signedOut } from './core/auth';

// Pages still being built show « Cette page arrive bientôt » (phases 2 to 6).
const shell = () => import('./layout/shell').then((m) => m.Shell);
const profile = () => import('./pages/career/profile');
const cv = () => import('./pages/career/cv');
const growth = () => import('./pages/growth/growth');
const search = () => import('./pages/apply/search');
const help = () => import('./pages/help/help').then((m) => m.HelpPage);
const helpRequest = () => import('./pages/help/request').then((m) => m.HelpRequestPage);
const notifications = () => import('./pages/notify/notifications').then((m) => m.NotificationsPage);
/** A link from a notification or an e-mail (/aide/…, /notifications): the same page in the user's own space. */
const inMySpace: CanActivateFn = (_route, state) => {
  const auth = inject(Auth);
  const user = auth.user();
  return inject(Router).parseUrl(user ? auth.home(user.role) + state.url : '/connexion');
};
/** Help and notifications, in each signed-in space. */
const everyone = [
  { path: 'notifications', title: 'Notifications', loadComponent: notifications },
  { path: 'aide', title: 'Aide', loadComponent: help },
  { path: 'aide/demandes/:id', title: 'Ma demande', loadComponent: helpRequest },
];

// Mino (core/companion.ts) is on every page (user, 2026-12-14). data.companion says how he behaves there; the three spaces hand
// 'espace' down to all their pages. Only the two PDF pages (pro/releve, cv/imprimer) go without him.
export const routes: Routes = [
  { path: '', canActivate: [signedOut], data: { companion: 'accueil' }, loadComponent: () => import('./pages/public/landing').then((m) => m.Landing) },
  { path: 'connexion', title: 'Connexion', canActivate: [signedOut], data: { companion: 'dort' }, loadComponent: () => import('./pages/public/auth-pages').then((m) => m.Login) },
  { path: 'inscription', title: 'Créer un compte', canActivate: [signedOut], data: { companion: 'dort' }, loadComponent: () => import('./pages/public/auth-pages').then((m) => m.Register) },
  { path: 'mot-de-passe-oublie', title: 'Mot de passe oublié', canActivate: [signedOut], data: { companion: 'dort' }, loadComponent: () => import('./pages/public/forgot').then((m) => m.ForgotPassword) },
  { path: 'a-propos', title: 'À propos', canActivate: [signedOut], data: { companion: 'calme' }, loadComponent: () => import('./pages/public/about').then((m) => m.AboutPage) },
  // Still open when signed in: privacy (linked from Settings), the coach application, the PDF pages, the payment return.
  { path: 'aide', title: 'Aide', pathMatch: 'full', data: { guest: true, companion: 'calme' }, loadComponent: help },
  { path: 'aide/demandes/:id', canActivate: [signedIn, inMySpace], children: [] },
  { path: 'notifications', canActivate: [signedIn, inMySpace], children: [] },
  { path: 'confidentialite', title: 'Confidentialité', data: { companion: 'calme' }, loadComponent: () => import('./pages/public/privacy').then((m) => m.PrivacyPage) },
  { path: 'compte-ferme', title: 'Compte fermé', canActivate: [signedOut], data: { companion: 'calme' }, loadComponent: () => import('./pages/public/closed').then((m) => m.ClosedPage) },
  { path: 'devenir-coach', title: 'Devenir coach', canActivate: [publicPage('candidate', 'coach')], data: { companion: 'accueil' }, loadComponent: () => import('./pages/coaching/become-coach').then((m) => m.BecomeCoach) },
  { path: 'pro/releve', title: 'Relevé · PDF', canActivate: [signedIn, hasRole('coach')], loadComponent: () => import('./pages/pro/statement').then((m) => m.EarningsStatement) },
  { path: 'cv/imprimer', title: 'CV · PDF', canActivate: [signedIn], loadComponent: () => import('./pages/career/cv-print').then((m) => m.CvPrint) },
  { path: 'paiement/retour', title: 'Paiement', canActivate: [signedIn], data: { companion: 'calme' }, loadComponent: () => import('./pages/candidate/payment-return').then((m) => m.PaymentReturn) },
  {
    path: 'app',
    canActivate: [signedIn, hasRole('candidate')],
    data: { space: 'candidate', companion: 'espace' },
    loadComponent: shell,
    children: [
      { path: '', title: 'Accueil', loadComponent: () => import('./pages/candidate/home').then((m) => m.CandidateHome) },
      { path: 'premiers-pas', title: 'Premiers pas', loadComponent: () => import('./pages/career/start').then((m) => m.CareerStart) },
      { path: 'entretien-de-depart', title: 'Entretien de départ', loadComponent: () => import('./pages/career/interview').then((m) => m.CareerInterview) },
      { path: 'entretien-de-depart/relire', title: 'Relire et créer le CV', loadComponent: () => import('./pages/career/review').then((m) => m.CareerReview) },
      { path: 'profil', title: 'Mon profil', loadComponent: () => profile().then((m) => m.ProfilePage) },
      { path: 'profil/cv', title: 'Mon CV', loadComponent: () => cv().then((m) => m.CvPage) },
      { path: 'profil/cv/modeles', title: 'Modèles de CV', loadComponent: () => cv().then((m) => m.CvTemplates) },
      { path: 'profil/competences', title: 'Compétences et langues', loadComponent: () => profile().then((m) => m.SkillsPage) },
      { path: 'profil/liens', title: 'Liens et documents', loadComponent: () => profile().then((m) => m.LinksPage) },
      { path: 'cv', pathMatch: 'full', redirectTo: 'profil/cv' },
      { path: 'mes-cv', title: 'Mes CV', loadComponent: () => import('./pages/career/cvs').then((m) => m.CvLibrary) },
      { path: 'cv/creer', title: 'Créer un CV', loadComponent: () => import('./pages/career/cv-target').then((m) => m.CvTargetNew) },
      { path: 'cv/:id/objectif', title: 'CV par objectif', loadComponent: () => import('./pages/career/cv-target').then((m) => m.CvTargetPage) },
      { path: 'cv/:id', title: 'CV', loadComponent: () => cv().then((m) => m.CvPage) },
      { path: 'cv/:id/modeles', title: 'Modèles de CV', loadComponent: () => cv().then((m) => m.CvTemplates) },
      { path: 'cv/:id/revue', title: 'Revue du CV', loadComponent: () => import('./pages/career/cv-review').then((m) => m.CvReviewPage) },
      { path: 'cv/:id/comparer', title: 'Comparer deux versions', loadComponent: () => import('./pages/career/cvs').then((m) => m.CvCompareView) },
      ...everyone,
      { path: 'etranger', title: 'Travailler à l’étranger', loadComponent: () => import('./pages/abroad/abroad').then((m) => m.AbroadPage) },
      { path: 'etranger/:code', title: 'Pays', loadComponent: () => import('./pages/abroad/abroad').then((m) => m.AbroadCountryPage) },
      { path: 'assistant', title: 'Assistant carrière', loadComponent: () => import('./pages/assistant/assistant').then((m) => m.AssistantPage) },
      { path: 'offres', title: 'Offres', loadComponent: () => search().then((m) => m.JobSearch) },
      { path: 'entreprises/:slug', title: 'Entreprise', loadComponent: () => import('./pages/apply/company').then((m) => m.CompanyPageView) },
      { path: 'premiers-pas/offres', title: 'Vos premières offres', loadComponent: () => search().then((m) => m.FirstOffers) },
      { path: 'candidatures', title: 'Mes candidatures', loadComponent: () => import('./pages/apply/applications').then((m) => m.Applications) },
      { path: 'candidatures/auto', title: 'Candidatures automatiques', loadComponent: () => import('./pages/apply/auto').then((m) => m.AutoApply) },
      { path: 'candidatures/:id', title: 'Candidature', loadComponent: () => import('./pages/apply/offer').then((m) => m.Offer) },
      { path: 'candidatures/:id/cv', title: 'CV pour cette offre', loadComponent: () => import('./pages/apply/offer-cv').then((m) => m.OfferCvPage) },
      { path: 'candidatures/:id/relance', title: 'Relancer', loadComponent: () => import('./pages/apply/follow-up').then((m) => m.FollowUpPage) },
      { path: 'candidatures/:id/preparer', title: 'Préparer l’entretien', loadComponent: () => import('./pages/apply/prep').then((m) => m.InterviewPrep) },
      { path: 'metiers', title: 'Mes métiers', loadComponent: () => import('./pages/paths/board').then((m) => m.PathsBoard) },
      { path: 'metiers/:id', title: 'Métier', loadComponent: () => import('./pages/paths/path').then((m) => m.PathPage) },
      { path: 'progresser', title: 'Besoins du marché', loadComponent: () => growth().then((m) => m.GrowthMarket) },
      { path: 'progresser/manques', title: 'Mes manques', loadComponent: () => growth().then((m) => m.GrowthGaps) },
      { path: 'progresser/certifications', title: 'Certifications', loadComponent: () => growth().then((m) => m.GrowthCertifications) },
      { path: 'progresser/projets', title: 'Projets', loadComponent: () => growth().then((m) => m.GrowthProjects) },
      { path: 'progresser/github', title: 'Mes projets GitHub', loadComponent: () => import('./pages/growth/github').then((m) => m.GrowthGithub) },
      { path: 'progresser/feuille-de-route', title: 'Ma feuille de route', loadComponent: () => growth().then((m) => m.GrowthRoadmap) },
      { path: 'entrainement', title: 'Salle d’entraînement', loadComponent: () => import('./pages/practice/home').then((m) => m.PracticeHome) },
      { path: 'entrainement/seances/:id', title: 'Séance', loadComponent: () => import('./pages/practice/session').then((m) => m.PracticeSession) },
      { path: 'entrainement/seances/:id/rapport', title: 'Rapport de séance', loadComponent: () => import('./pages/practice/report').then((m) => m.PracticeReport) },
      { path: 'entrainement/comparer', title: 'Comparer deux séances', loadComponent: () => import('./pages/practice/compare').then((m) => m.PracticeCompare) },
      { path: 'entrainement/progres', title: 'Mes progrès', loadComponent: () => import('./pages/practice/progress').then((m) => m.PracticeProgress) },
      { path: 'entrainement/questions', title: 'Mes questions', loadComponent: () => import('./pages/practice/bank').then((m) => m.PracticeBank) },
      { path: 'coachs', title: 'Trouver un coach', loadComponent: () => import('./pages/coaching/find-coach').then((m) => m.FindCoach) },
      { path: 'coachs/:id', title: 'Coach', loadComponent: () => import('./pages/coaching/coach-profile').then((m) => m.CoachProfilePage) },
      { path: 'reservations/:id', title: 'Ma réservation', loadComponent: () => import('./pages/coaching/booking').then((m) => m.BookingPage) },
      { path: 'messages', title: 'Messages', data: { side: 'candidate' }, loadComponent: () => import('./pages/coaching/messages').then((m) => m.Messages) },
      { path: 'parametres', title: 'Paramètres', loadComponent: () => import('./pages/account/settings').then((m) => m.SettingsPage) },
      // Billing is off (everyone is on the free plan): the pass page is kept in the code, not reachable.
      { path: 'pass', pathMatch: 'full', redirectTo: 'entrainement' },
    ],
  },
  {
    path: 'pro',
    canActivate: [signedIn, hasRole('coach')],
    data: { space: 'coach', companion: 'espace' },
    loadComponent: shell,
    children: [
      { path: 'parametres', title: 'Paramètres', loadComponent: () => import('./pages/account/settings').then((m) => m.SettingsPage) },
      ...everyone,
      { path: '', title: 'Tableau de bord', loadComponent: () => import('./pages/pro/home').then((m) => m.ProHomePage) },
      { path: 'agenda', title: 'Agenda', loadComponent: () => import('./pages/pro/agenda').then((m) => m.ProAgendaPage) },
      { path: 'seances/:id', title: 'Séance', loadComponent: () => import('./pages/pro/session').then((m) => m.ProSessionPage) },
      { path: 'clients', title: 'Clients', loadComponent: () => import('./pages/pro/clients').then((m) => m.ProClientsPage) },
      { path: 'clients/:id', title: 'Fiche client', loadComponent: () => import('./pages/pro/clients').then((m) => m.ProClientPage) },
      { path: 'messages', title: 'Messages', data: { side: 'coach' }, loadComponent: () => import('./pages/coaching/messages').then((m) => m.Messages) },
      { path: 'exercices', title: 'Exercices', loadComponent: () => import('./pages/pro/exercises').then((m) => m.ProExercisesPage) },
      { path: 'exercices/:id', title: 'Exercice', loadComponent: () => import('./pages/pro/exercises').then((m) => m.ProExercisePage) },
      { path: 'revenus', title: 'Revenus', loadComponent: () => import('./pages/pro/earnings').then((m) => m.ProEarningsPage) },
      { path: 'avis', title: 'Avis', loadComponent: () => import('./pages/pro/reviews').then((m) => m.ProReviewsPage) },
      { path: 'profil', title: 'Mon profil public', loadComponent: () => import('./pages/pro/profile').then((m) => m.ProProfilePage) },
      { path: 'profil/apercu', title: 'Aperçu du profil', data: { preview: true }, loadComponent: () => import('./pages/coaching/coach-profile').then((m) => m.CoachProfilePage) },
      { path: 'programmes', title: 'Programmes', data: { focus: 'formats' }, loadComponent: () => import('./pages/pro/profile').then((m) => m.ProProfilePage) },
    ],
  },
  {
    path: 'admin',
    canActivate: [signedIn, hasRole('admin')],
    data: { space: 'admin', companion: 'espace' },
    loadComponent: shell,
    children: [
      { path: 'parametres', title: 'Paramètres', loadComponent: () => import('./pages/account/settings').then((m) => m.SettingsPage) },
      ...everyone,
      { path: 'support', title: 'Support', loadComponent: () => import('./pages/admin/support').then((m) => m.AdminSupport) },
      { path: '', title: 'Vue d’ensemble', loadComponent: () => import('./pages/admin/overview').then((m) => m.AdminOverview) },
      { path: 'consommation', title: 'Consommation IA', loadComponent: () => import('./pages/admin/usage').then((m) => m.AdminUsage) },
      { path: 'visiteurs', title: 'Visiteurs', loadComponent: () => import('./pages/admin/visitors').then((m) => m.AdminVisitors) },
      { path: 'forfaits', title: 'Forfaits', loadComponent: () => import('./pages/admin/plans').then((m) => m.AdminPlans) },
      { path: 'ia', title: 'IA', loadComponent: () => import('./pages/admin/ai').then((m) => m.AdminAi) },
      { path: 'recherche', title: 'Recherche approfondie', loadComponent: () => import('./pages/admin/search').then((m) => m.AdminSearch) },
      { path: 'comptes', title: 'Comptes', loadComponent: () => import('./pages/admin/accounts').then((m) => m.AdminAccounts) },
      { path: 'journal', title: 'Journal', loadComponent: () => import('./pages/admin/journal').then((m) => m.AdminJournal) },
      { path: 'coachs', title: 'Coachs', loadComponent: () => import('./pages/admin/coaches').then((m) => m.AdminCoaches) },
      { path: 'codes', title: 'Codes promo', loadComponent: () => import('./pages/admin/coupons').then((m) => m.AdminCoupons) },
    ],
  },
  { path: '**', title: 'Page introuvable', data: { companion: 'perdu' }, loadComponent: () => import('./pages/soon').then((m) => m.NotFound) },
];
