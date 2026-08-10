"use client";

import { FormEvent, useEffect, useMemo, useState } from "react";

const API_BASE_URL = process.env.NEXT_PUBLIC_SITEPROBE_API_BASE_URL ?? "";
const TERMINAL_STATUSES = new Set(["COMPLETED", "PARTIAL", "FAILED", "CANCELLED"]);

type ScanProfile = "QUICK" | "STANDARD" | "FULL" | "CUSTOM";
type ScanStatus =
  | "QUEUED"
  | "VALIDATING"
  | "DISCOVERING"
  | "CRAWLING"
  | "BROWSER_ANALYSIS"
  | "LIGHTHOUSE"
  | "CONSOLIDATING"
  | "COMPLETED"
  | "PARTIAL"
  | "FAILED"
  | "CANCELLED";

type EffectiveLimits = {
  maxPages: number;
  maxDepth: number;
  browserPageBudget: number;
  lighthousePageBudget: number;
  deadlineSeconds: number;
};

type AcceptedScan = {
  scanId: string;
  status: "QUEUED";
  cancelToken: string;
  effectiveLimits: EffectiveLimits;
};

type ScanSnapshot = {
  scanId: string;
  status: ScanStatus;
  target: {
    requestedUrl: string;
    normalizedUrl: string | null;
    finalUrl: string | null;
  };
  profile: ScanProfile;
  progress: {
    stage: ScanStatus;
    completedTasks: number;
    plannedTasks: number;
    message: string | null;
  };
  coverage: {
    discoveredUrls: number;
    crawledPages: number;
    browserPages: number;
    lighthousePages: number;
    skippedByRobots: number;
    failedPages: number;
  };
  reportUrl: string | null;
  createdAt: string;
  completedAt: string | null;
};

type FindingEvidence = {
  type: string;
  observationId: string;
  sourceUrl: string;
  selector: string | null;
  excerpt: string | null;
  redacted: boolean;
  data: Record<string, unknown>;
};

type Finding = {
  findingId: string;
  pageId: string | null;
  ruleId: string;
  category: string;
  classification: string;
  severity: string;
  confidence: string;
  impact: string;
  effort: string;
  titleSimple: string;
  descriptionSimple: string;
  titleDeveloper: string;
  descriptionDeveloper: string;
  recommendation: string;
  affectedUrls: string[];
  sourceEngines: string[];
  references: string[];
  evidence: FindingEvidence[];
};

type FindingPage = {
  total: number;
  limit: number;
  offset: number;
  items: Finding[];
};

type FindingGroup = {
  key: string;
  ruleId: string;
  representative: Finding;
  findings: Finding[];
  affectedUrls: string[];
  evidence: FindingEvidence[];
  pageCount: number;
  repeatedTemplate: boolean;
};

const statusLabels: Record<ScanStatus, string> = {
  QUEUED: "In coda",
  VALIDATING: "Validazione",
  DISCOVERING: "Scoperta URL",
  CRAWLING: "Scansione pagine",
  BROWSER_ANALYSIS: "Analisi browser",
  LIGHTHOUSE: "Lighthouse",
  CONSOLIDATING: "Consolidamento",
  COMPLETED: "Completata",
  PARTIAL: "Completata parzialmente",
  FAILED: "Fallita",
  CANCELLED: "Annullata",
};

const classificationLabels: Record<string, string> = {
  ERROR: "Errori",
  WARNING: "Avvisi",
  OPPORTUNITY: "Opportunità",
  MANUAL_REVIEW: "Da verificare",
  EXECUTION_ERROR: "Errore esecuzione",
  PASSED: "Superati",
  NOT_APPLICABLE: "Non applicabili",
};

const categoryLabels: Record<string, string> = {
  SECURITY: "Sicurezza",
  PERFORMANCE: "Performance",
  ACCESSIBILITY: "Accessibilità",
  TECHNICAL_SEO: "SEO tecnico",
  INFRASTRUCTURE: "Infrastruttura",
  PRIVACY: "Privacy",
  CRAWL: "Crawl",
  CONSISTENCY: "Coerenza",
};

const severityLabels: Record<string, string> = {
  CRITICAL: "Critica",
  HIGH: "Alta",
  MEDIUM: "Media",
  LOW: "Bassa",
  INFO: "Informativa",
};

const levelLabels: Record<string, string> = {
  HIGH: "Alto",
  MEDIUM: "Medio",
  LOW: "Basso",
  INFO: "Informativo",
};

const effortLabels: Record<string, string> = {
  HIGH: "Elevato",
  MEDIUM: "Medio",
  LOW: "Ridotto",
  INFO: "Minimo",
};

const evidenceLabels: Record<string, string> = {
  HTTP_EXCHANGE: "Scambio HTTP",
  HTTP_HEADER: "Header HTTP",
  DOM_NODE: "Elemento HTML",
  CRAWL_GRAPH: "Struttura del sito",
  ROBOTS: "Regole robots.txt",
  SITEMAP: "Sitemap",
};

const severityOrder: Record<string, number> = {
  CRITICAL: 0,
  HIGH: 1,
  MEDIUM: 2,
  LOW: 3,
  INFO: 4,
};

type FindingCopy = Pick<Finding, "titleSimple" | "descriptionSimple" | "recommendation">;

const italianFindingCopy: Record<string, FindingCopy> = {
  "security.csp.missing": {
    titleSimple: "Manca la Content Security Policy (CSP)",
    descriptionSimple: "Il sito non limita esplicitamente le sorgenti da cui il browser può caricare contenuti e script.",
    recommendation: "Introduci prima una CSP in modalità report-only, poi applica una policy restrittiva.",
  },
  "security.xcto.missing": {
    titleSimple: "Manca la protezione contro il MIME sniffing",
    descriptionSimple: "Il browser potrebbe interpretare alcuni file con un tipo diverso da quello dichiarato dal server.",
    recommendation: "Aggiungi l’header X-Content-Type-Options con valore nosniff.",
  },
  "security.referrer-policy.missing": {
    titleSimple: "Manca una Referrer Policy esplicita",
    descriptionSimple: "Il sito usa le impostazioni predefinite del browser per decidere quali informazioni sull’URL condividere.",
    recommendation: "Imposta una policy esplicita, ad esempio strict-origin-when-cross-origin.",
  },
  "security.hsts.missing": {
    titleSimple: "Manca la protezione HSTS",
    descriptionSimple: "Il sito HTTPS non obbliga le visite successive a usare una connessione sicura.",
    recommendation: "Aggiungi Strict-Transport-Security dopo aver verificato che tutto il sito funzioni correttamente in HTTPS.",
  },
  "perf.script.blocking-head": {
    titleSimple: "Alcuni script bloccano il caricamento iniziale",
    descriptionSimple: "Gli script presenti nell’head possono rallentare la visualizzazione della pagina.",
    recommendation: "Usa defer, async o moduli; in alternativa sposta gli script non essenziali fuori dall’head.",
  },
  "perf.script.count-high": {
    titleSimple: "La pagina contiene molti script",
    descriptionSimple: "Un numero elevato di script può aumentare traffico, tempi di caricamento e lavoro del browser.",
    recommendation: "Accorpa i bundle ed elimina gli script di terze parti non necessari.",
  },
  "perf.image.dimensions-missing": {
    titleSimple: "Alcune immagini non dichiarano le dimensioni",
    descriptionSimple: "Senza larghezza e altezza riservate, il contenuto può spostarsi mentre la pagina si carica.",
    recommendation: "Dichiara width e height oppure usa una proporzione CSS stabile.",
  },
  "crawl.external-link.broken": {
    titleSimple: "Un link esterno controllato non risponde",
    descriptionSimple: "Nel campione analizzato è presente almeno un collegamento verso una destinazione non raggiungibile.",
    recommendation: "Verifica manualmente la destinazione e correggi o rimuovi il collegamento.",
  },
  "crawl.internal-link.broken": {
    titleSimple: "Sono presenti link interni non funzionanti",
    descriptionSimple: "Uno o più collegamenti interni portano a pagine non raggiungibili o con errore.",
    recommendation: "Correggi, sostituisci o rimuovi i link interni indicati nelle evidenze.",
  },
  "crawl.depth-budget-reached": {
    titleSimple: "La scansione ha raggiunto la profondità impostata",
    descriptionSimple: "Alcuni URL più profondi non sono stati visitati a causa del limite scelto per questa scansione.",
    recommendation: "Aumenta la profondità solo se vuoi analizzare anche le sezioni più lontane dalla pagina iniziale.",
  },
  "crawl.page-budget-reached": {
    titleSimple: "La scansione ha raggiunto il numero massimo di pagine",
    descriptionSimple: "Sono stati scoperti altri URL, ma il profilo scelto non consentiva di visitarli.",
    recommendation: "Usa il profilo Standard, Full o Personalizzato per ampliare la copertura.",
  },
  "crawl.content-type.binary-linked": {
    titleSimple: "Alcuni link interni puntano a file non HTML",
    descriptionSimple: "Il sito collega documenti o file binari che SiteProbe registra senza scaricare integralmente.",
    recommendation: "Verifica che questi file siano intenzionali, raggiungibili e descritti chiaramente nei link.",
  },
  "seo.sitemap.missing": {
    titleSimple: "Non è stata trovata una sitemap",
    descriptionSimple: "SiteProbe non ha trovato una sitemap né in robots.txt né nella posizione standard.",
    recommendation: "Se il sito ha più pagine, pubblica una sitemap e dichiarala nel file robots.txt.",
  },
  "seo.title.missing": {
    titleSimple: "Manca il titolo SEO della pagina",
    descriptionSimple: "Utenti e motori di ricerca non ricevono un titolo descrittivo per questa pagina.",
    recommendation: "Aggiungi un elemento title unico e descrittivo.",
  },
  "seo.description.missing": {
    titleSimple: "Manca la meta description",
    descriptionSimple: "La pagina non fornisce una descrizione sintetica ai motori di ricerca.",
    recommendation: "Aggiungi una meta description chiara e specifica per la pagina.",
  },
  "a11y.image.alt-missing": {
    titleSimple: "Alcune immagini non hanno un testo alternativo",
    descriptionSimple: "Le immagini senza attributo alt non sono comprensibili per chi usa tecnologie assistive.",
    recommendation: "Aggiungi un testo alternativo significativo, oppure alt vuoto per le immagini decorative.",
  },
  "a11y.heading.h1-missing": {
    titleSimple: "Manca il titolo principale H1",
    descriptionSimple: "La pagina non espone chiaramente il proprio argomento principale.",
    recommendation: "Aggiungi un H1 che identifichi il contenuto principale della pagina.",
  },
};

function localizeFinding(finding: Finding): FindingCopy {
  return italianFindingCopy[finding.ruleId] ?? finding;
}

type ResultGroup = "PROBLEMS" | "IMPROVEMENTS" | "SCAN_NOTES" | "PASSED";

const scanNoteRules = new Set([
  "crawl.depth-budget-reached",
  "crawl.page-budget-reached",
  "crawl.content-type.binary-linked",
]);

function resultGroup(finding: Finding): ResultGroup {
  if (["PASSED", "NOT_APPLICABLE"].includes(finding.classification)) return "PASSED";
  if (scanNoteRules.has(finding.ruleId)) return "SCAN_NOTES";
  if (finding.classification === "OPPORTUNITY") return "IMPROVEMENTS";
  return "PROBLEMS";
}

function resultGroupLabel(finding: Finding) {
  const group = resultGroup(finding);
  if (group === "PASSED") return "Controllo superato";
  if (group === "IMPROVEMENTS") return "Miglioramento facoltativo";
  if (group === "SCAN_NOTES") return "Nota sulla copertura";
  return ["CRITICAL", "HIGH"].includes(finding.severity)
    ? "Da correggere con priorità"
    : "Correzione consigliata";
}

function groupFindings(findings: Finding[]): FindingGroup[] {
  const templateFinding = findings.find((finding) =>
    finding.ruleId === "crawl.template-error-cluster" && resultGroup(finding) !== "PASSED");
  const repeatedRules = new Set<string>();
  templateFinding?.evidence.forEach((evidence) => {
    const examples = evidence.data.examples;
    if (Array.isArray(examples)) {
      examples.filter((value): value is string => typeof value === "string")
        .forEach((ruleId) => repeatedRules.add(ruleId));
    }
  });

  const groups = new Map<string, Finding[]>();
  findings.forEach((finding) => {
    if (finding.ruleId === "crawl.template-error-cluster") return;
    const key = `${resultGroup(finding)}:${finding.ruleId}`;
    groups.set(key, [...(groups.get(key) ?? []), finding]);
  });

  return [...groups.entries()].map(([key, items]) => {
    const representative = [...items].sort((left, right) =>
      (severityOrder[left.severity] ?? 99) - (severityOrder[right.severity] ?? 99))[0];
    const affectedUrls = [...new Set(items.flatMap((finding) => finding.affectedUrls))];
    const pageIds = new Set(items.map((finding) => finding.pageId).filter(Boolean));
    return {
      key,
      ruleId: representative.ruleId,
      representative,
      findings: items,
      affectedUrls,
      evidence: items.flatMap((finding) => finding.evidence),
      pageCount: Math.max(pageIds.size, affectedUrls.length, 1),
      repeatedTemplate: repeatedRules.has(representative.ruleId),
    };
  });
}

function progressMessage(scan: ScanSnapshot | null) {
  if (!scan) return "La scansione è stata accodata.";
  if (scan.status === "COMPLETED") return "Scansione completata correttamente.";
  if (scan.status === "PARTIAL") return "Scansione completata con copertura parziale.";
  if (scan.status === "CANCELLED") return "Scansione annullata.";

  const messages: Record<string, string> = {
    "The target host could not be resolved.": "Il dominio inserito non può essere risolto.",
    "The target resolves to a non-public network address.": "Il dominio punta a un indirizzo di rete non pubblico.",
    "The HTTP transport failed.": "Non è stato possibile contattare il sito.",
    "The redirect target was rejected by policy.": "Un reindirizzamento è stato bloccato dalle regole di sicurezza.",
    "The scan deadline was exceeded.": "La scansione ha superato il tempo massimo disponibile.",
  };
  if (scan.progress.message && messages[scan.progress.message]) return messages[scan.progress.message];
  if (scan.status === "FAILED") return "La scansione non è riuscita. Controlla il dominio e riprova.";

  const runningMessages: Partial<Record<ScanStatus, string>> = {
    QUEUED: "In attesa di iniziare…",
    VALIDATING: "Controllo del dominio e della sicurezza…",
    DISCOVERING: "Ricerca delle pagine del sito…",
    CRAWLING: "Analisi delle pagine trovate…",
    BROWSER_ANALYSIS: "Analisi nel browser…",
    LIGHTHOUSE: "Misurazione delle prestazioni…",
    CONSOLIDATING: "Preparazione del risultato finale…",
  };
  return runningMessages[scan.status] ?? scan.progress.message ?? "Scansione in corso…";
}

function normalizeUrl(value: string) {
  const clean = value.trim();
  if (!clean) return clean;
  return /^https?:\/\//i.test(clean) ? clean : `https://${clean}`;
}

function duration(start: string, end: string | null) {
  const milliseconds = new Date(end ?? Date.now()).getTime() - new Date(start).getTime();
  if (!Number.isFinite(milliseconds) || milliseconds < 0) return "—";
  return `${Math.max(1, Math.round(milliseconds / 1000))}s`;
}

function classificationTone(classification: string) {
  if (classification === "ERROR" || classification === "EXECUTION_ERROR") return "danger";
  if (classification === "WARNING" || classification === "MANUAL_REVIEW") return "warning";
  if (classification === "OPPORTUNITY") return "opportunity";
  if (classification === "PASSED") return "passed";
  return "neutral";
}

async function readApi<T>(path: string, init?: RequestInit): Promise<T> {
  const headers = new Headers(init?.headers);
  headers.set("Accept", "application/json");
  if (init?.body) headers.set("Content-Type", "application/json");

  const response = await fetch(`${API_BASE_URL}${path}`, {
    ...init,
    headers,
  });
  const content = await response.text();
  const body = content ? parseJson(content) : null;
  if (!response.ok) {
    const problem = body as { detail?: string; title?: string } | null;
    throw new Error(
      problem?.detail ?? problem?.title ?? `Richiesta non riuscita (${response.status}).`,
    );
  }
  return body as T;
}

function parseJson(value: string): unknown {
  try {
    return JSON.parse(value);
  } catch {
    return null;
  }
}

export default function Home() {
  const [url, setUrl] = useState("ceccarani.it");
  const [profile, setProfile] = useState<ScanProfile>("STANDARD");
  const [maxPages, setMaxPages] = useState(25);
  const [maxDepth, setMaxDepth] = useState(3);
  const [respectRobots, setRespectRobots] = useState(true);
  const [includeSubdomains, setIncludeSubdomains] = useState(false);
  const [accepted, setAccepted] = useState<AcceptedScan | null>(null);
  const [scan, setScan] = useState<ScanSnapshot | null>(null);
  const [findings, setFindings] = useState<Finding[]>([]);
  const [loadingFindings, setLoadingFindings] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [health, setHealth] = useState<"checking" | "up" | "down">("checking");
  const [outcomeFilter, setOutcomeFilter] = useState<ResultGroup | "ALL">("PROBLEMS");
  const [categoryFilter, setCategoryFilter] = useState("ALL");
  const [severityFilter, setSeverityFilter] = useState("ALL");
  const [search, setSearch] = useState("");
  const [expanded, setExpanded] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    readApi<{ status: string }>("/actuator/health")
      .then((response) => active && setHealth(response.status === "UP" ? "up" : "down"))
      .catch(() => active && setHealth("down"));
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    if (!accepted?.scanId) return;
    const scanId = accepted.scanId;
    let active = true;
    let timer: ReturnType<typeof setTimeout> | undefined;

    async function poll() {
      try {
        const snapshot = await readApi<ScanSnapshot>(`/api/v1/scans/${scanId}`);
        if (!active) return;
        setScan(snapshot);
        setError(null);
        if (TERMINAL_STATUSES.has(snapshot.status)) {
          await loadAllFindings(snapshot.scanId, active);
          return;
        }
        timer = setTimeout(poll, 900);
      } catch (cause) {
        if (!active) return;
        setError(cause instanceof Error ? cause.message : "Impossibile leggere lo stato della scansione.");
        timer = setTimeout(poll, 2500);
      }
    }

    async function loadAllFindings(scanId: string, stillActive: boolean) {
      setLoadingFindings(true);
      try {
        const collected: Finding[] = [];
        let offset = 0;
        let total = 0;
        do {
          const page = await readApi<FindingPage>(
            `/api/v1/scans/${scanId}/findings?limit=200&offset=${offset}`,
          );
          total = page.total;
          collected.push(...page.items);
          offset += page.items.length;
          if (page.items.length === 0) break;
        } while (offset < total);
        if (active && stillActive) setFindings(collected);
      } catch (cause) {
        if (active && stillActive) {
          setError(cause instanceof Error ? cause.message : "Impossibile caricare i risultati.");
        }
      } finally {
        if (active && stillActive) setLoadingFindings(false);
      }
    }

    poll();
    return () => {
      active = false;
      if (timer) clearTimeout(timer);
    };
  }, [accepted?.scanId]);

  const findingGroups = useMemo(() => groupFindings(findings), [findings]);

  const categories = useMemo(
    () => [...new Set(findingGroups.map((group) => group.representative.category))].sort(),
    [findingGroups],
  );

  const groupCounts = useMemo(() => findingGroups.reduce<Record<ResultGroup, number>>((counts, group) => {
    counts[resultGroup(group.representative)] += 1;
    return counts;
  }, { PROBLEMS: 0, IMPROVEMENTS: 0, SCAN_NOTES: 0, PASSED: 0 }), [findingGroups]);

  const problemCount = groupCounts.PROBLEMS;
  const improvementCount = groupCounts.IMPROVEMENTS;
  const scanNoteCount = groupCounts.SCAN_NOTES;
  const passedCount = groupCounts.PASSED;
  const highPriorityCount = useMemo(
    () => findingGroups.filter((group) =>
      resultGroup(group.representative) === "PROBLEMS" &&
      ["CRITICAL", "HIGH"].includes(group.representative.severity)).length,
    [findingGroups],
  );

  const hasSecondaryFilters = Boolean(
    search.trim() || categoryFilter !== "ALL" || severityFilter !== "ALL",
  );

  const filteredFindings = useMemo(() => {
    const query = search.trim().toLowerCase();
    return findingGroups
      .filter((group) => {
      const finding = group.representative;
      const localized = localizeFinding(finding);
      const outcomeMatches = outcomeFilter === "ALL" || resultGroup(finding) === outcomeFilter;
      const categoryMatches = categoryFilter === "ALL" || finding.category === categoryFilter;
      const severityMatches =
        outcomeFilter !== "PROBLEMS" || severityFilter === "ALL" || finding.severity === severityFilter;
      const searchMatches =
        !query ||
        finding.ruleId.toLowerCase().includes(query) ||
        finding.titleSimple.toLowerCase().includes(query) ||
        localized.titleSimple.toLowerCase().includes(query) ||
        finding.descriptionSimple.toLowerCase().includes(query) ||
        localized.descriptionSimple.toLowerCase().includes(query) ||
        finding.recommendation.toLowerCase().includes(query) ||
        localized.recommendation.toLowerCase().includes(query) ||
        group.affectedUrls.some((item) => item.toLowerCase().includes(query));
      return outcomeMatches && categoryMatches && severityMatches && searchMatches;
    })
      .sort((left, right) =>
        (severityOrder[left.representative.severity] ?? 99) - (severityOrder[right.representative.severity] ?? 99) ||
        left.representative.titleSimple.localeCompare(right.representative.titleSimple),
      );
  }, [findingGroups, outcomeFilter, categoryFilter, severityFilter, search]);

  const progressPercent = scan
    ? scan.progress.plannedTasks > 0
      ? Math.min(100, Math.round((scan.progress.completedTasks / scan.progress.plannedTasks) * 100))
      : 0
    : accepted
      ? 4
      : 0;

  const isRunning = Boolean(accepted && (!scan || !TERMINAL_STATUSES.has(scan.status)));
  const hasResult = Boolean(scan && TERMINAL_STATUSES.has(scan.status));

  async function submitScan(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const normalizedUrl = normalizeUrl(url);
    if (!normalizedUrl) {
      setError("Inserisci un dominio o un URL da analizzare.");
      return;
    }
    setSubmitting(true);
    setError(null);
    setScan(null);
    setFindings([]);
    setExpanded(null);
    try {
      const payload: Record<string, unknown> = { url: normalizedUrl, profile };
      if (profile === "CUSTOM") {
        payload.options = { maxPages, maxDepth, respectRobots, includeSubdomains };
      }
      const response = await readApi<AcceptedScan>("/api/v1/scans", {
        method: "POST",
        body: JSON.stringify(payload),
      });
      setAccepted(response);
      setHealth("up");
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "Impossibile avviare la scansione.");
      setHealth("down");
    } finally {
      setSubmitting(false);
    }
  }

  async function cancelScan() {
    if (!accepted) return;
    try {
      await readApi<void>(`/api/v1/scans/${accepted.scanId}`, {
        method: "DELETE",
        headers: { "X-Cancel-Token": accepted.cancelToken },
      });
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "Impossibile annullare la scansione.");
    }
  }

  function reset() {
    setAccepted(null);
    setScan(null);
    setFindings([]);
    setError(null);
    setExpanded(null);
    setOutcomeFilter("PROBLEMS");
    setCategoryFilter("ALL");
    setSeverityFilter("ALL");
    setSearch("");
  }

  function changeOutcome(next: ResultGroup | "ALL") {
    setOutcomeFilter(next);
    setSeverityFilter("ALL");
    setExpanded(null);
  }

  function clearSecondaryFilters() {
    setCategoryFilter("ALL");
    setSeverityFilter("ALL");
    setSearch("");
  }

  return (
    <main className="app-shell">
      <header className="topbar">
        <a className="brand" href="#top" aria-label="SiteProbe, torna all’inizio">
          <span className="brand-mark" aria-hidden="true">SP</span>
          <span>SiteProbe</span>
          <span className="brand-badge">WP4</span>
        </a>
        <div className={`health health-${health}`}>
          <span className="health-dot" aria-hidden="true" />
          {health === "checking" ? "Verifica API" : health === "up" ? "API connessa" : "API non raggiungibile"}
        </div>
      </header>

      <section className="hero" id="top">
        <div className="eyebrow"><span /> Website technical analyzer</div>
        <h1>Analizza un sito.<br /><em>Capisci cosa sistemare.</em></h1>
        <p className="hero-copy">
          Inserisci un dominio: SiteProbe controlla HTTP, TLS, sicurezza, SEO tecnico,
          accessibilità, performance statica e struttura di crawl.
        </p>

        <form className="scan-form" onSubmit={submitScan}>
          <label className="sr-only" htmlFor="target-url">Dominio o URL</label>
          <div className="url-field">
            <span aria-hidden="true">https://</span>
            <input
              id="target-url"
              value={url.replace(/^https?:\/\//i, "")}
              onChange={(event) => setUrl(event.target.value)}
              placeholder="esempio.it"
              autoComplete="url"
              inputMode="url"
              disabled={submitting || isRunning}
            />
          </div>
          <label className="sr-only" htmlFor="profile">Profilo scansione</label>
          <select
            id="profile"
            value={profile}
            onChange={(event) => setProfile(event.target.value as ScanProfile)}
            disabled={submitting || isRunning}
          >
            <option value="QUICK">Quick · 1 pagina</option>
            <option value="STANDARD">Standard · consigliato</option>
            <option value="FULL">Full · copertura ampia</option>
            <option value="CUSTOM">Personalizzato</option>
          </select>
          <button className="primary-button" type="submit" disabled={submitting || isRunning}>
            {submitting ? "Avvio…" : isRunning ? "Scansione attiva" : "Avvia scansione"}
            <span aria-hidden="true">→</span>
          </button>

          {profile === "CUSTOM" && !isRunning && (
            <div className="custom-options">
              <label>
                Pagine massime
                <input type="number" min="1" max="500" value={maxPages}
                  onChange={(event) => setMaxPages(Number(event.target.value))} />
              </label>
              <label>
                Profondità massima
                <input type="number" min="0" max="10" value={maxDepth}
                  onChange={(event) => setMaxDepth(Number(event.target.value))} />
              </label>
              <label className="check-option">
                <input type="checkbox" checked={respectRobots}
                  onChange={(event) => setRespectRobots(event.target.checked)} />
                Rispetta robots.txt
              </label>
              <label className="check-option">
                <input type="checkbox" checked={includeSubdomains}
                  onChange={(event) => setIncludeSubdomains(event.target.checked)} />
                Includi sottodomini
              </label>
            </div>
          )}
        </form>

        {health === "down" && !error && (
          <p className="connection-note">
            Avvia prima l’API SiteProbe locale sulla porta 8080; questa pagina si ricollegherà al prossimo tentativo.
          </p>
        )}
        {error && <div className="error-banner" role="alert"><strong>Attenzione</strong>{error}</div>}
      </section>

      {(accepted || scan) && (
        <section className="scan-panel" aria-live="polite">
          <div className="panel-heading">
            <div>
              <span className="section-kicker">Scansione corrente</span>
              <h2>{scan?.target.finalUrl ?? scan?.target.requestedUrl ?? normalizeUrl(url)}</h2>
            </div>
            <div className="panel-actions">
              {isRunning && <button className="ghost-button danger-text" type="button" onClick={cancelScan}>Annulla</button>}
              {hasResult && <button className="ghost-button" type="button" onClick={reset}>Nuova scansione</button>}
            </div>
          </div>

          <div className="status-row">
            <span className={`status-pill status-${(scan?.status ?? "QUEUED").toLowerCase()}`}>
              <span /> {statusLabels[scan?.status ?? "QUEUED"]}
            </span>
            {scan && <span>{duration(scan.createdAt, scan.completedAt)}</span>}
            {accepted?.effectiveLimits && (
              <span>Copertura: fino a {accepted.effectiveLimits.maxPages} {accepted.effectiveLimits.maxPages === 1 ? "pagina" : "pagine"}</span>
            )}
          </div>

          <div className="progress-track" aria-label={`Avanzamento ${progressPercent}%`}>
            <span style={{ width: `${progressPercent}%` }} />
          </div>
          <div className="progress-copy">
            <span>{progressMessage(scan)}</span>
            <strong>{progressPercent}%</strong>
          </div>

          {scan && (
            <div className="coverage-grid">
              <Metric value={scan.coverage.discoveredUrls} label="Pagine trovate" detail="Compresa la pagina iniziale" />
              <Metric value={scan.coverage.crawledPages} label="Pagine controllate" detail="Contenuto e collegamenti" />
              <Metric value={scan.coverage.skippedByRobots} label="Non analizzate" detail="Bloccate da robots.txt" />
              <Metric value={scan.coverage.failedPages} label="Non raggiungibili" detail="Pagine con errore di accesso" tone={scan.coverage.failedPages ? "danger" : "good"} />
            </div>
          )}
        </section>
      )}

      {hasResult && (
        <section className="results-section">
          <div className="results-heading">
            <div>
              <span className="section-kicker">Risultato della scansione</span>
              <h2>{loadingFindings ? "Caricamento risultati…" : highPriorityCount > 0
                ? `${highPriorityCount} ${highPriorityCount === 1 ? "priorità alta" : "priorità alte"}`
                : problemCount > 0 ? `${problemCount} correzioni consigliate` : "Nessun problema importante"}</h2>
              {!loadingFindings && <p className="results-subtitle">{findings.length} osservazioni raggruppate in {findingGroups.length} tipologie. Le note sulla scansione non sono errori del sito.</p>}
            </div>
          </div>

          {!loadingFindings && findings.length > 0 && (
            <>
              <div className={`result-verdict ${highPriorityCount > 0 ? "needs-attention" : "all-clear"}`}>
                <span className="verdict-mark" aria-hidden="true">{highPriorityCount > 0 ? "!" : "✓"}</span>
                <div>
                  <strong>{highPriorityCount > 0
                    ? `Il sito è raggiungibile. Parti da ${highPriorityCount === 1 ? "questa correzione" : "queste correzioni"}.`
                    : problemCount > 0 ? "Il sito è raggiungibile e non risultano problemi urgenti." : "Il sito è raggiungibile e non sono emersi problemi da correggere."}</strong>
                  <p>{highPriorityCount > 0
                    ? `Ci sono inoltre ${Math.max(0, problemCount - highPriorityCount)} correzioni meno urgenti e ${improvementCount} miglioramenti facoltativi.`
                    : `Puoi valutare ${improvementCount} miglioramenti facoltativi. Le note di copertura sono separate dai problemi.`}</p>
                </div>
              </div>

              <div className="overview-grid overview-grid-four" aria-label="Riepilogo dei risultati">
                <div className="overview-card overview-issues">
                  <span>Da correggere</span>
                  <strong>{problemCount}</strong>
                  <small>{highPriorityCount} con priorità alta</small>
                </div>
                <div className="overview-card overview-improvements">
                  <span>Miglioramenti</span>
                  <strong>{improvementCount}</strong>
                  <small>Utili, ma non sono errori</small>
                </div>
                <div className="overview-card overview-passed">
                  <span>Verifiche OK</span>
                  <strong>{passedCount}</strong>
                  <small>Non richiedono interventi</small>
                </div>
                <div className="overview-card">
                  <span>Note scansione</span>
                  <strong>{scanNoteCount}</strong>
                  <small>Limiti o informazioni, non errori</small>
                </div>
              </div>

              <div className="filter-panel">
                <div className="filter-heading">
                  <strong>Scegli cosa vuoi vedere</strong>
                  {hasSecondaryFilters && <button type="button" onClick={clearSecondaryFilters}>Azzera filtri</button>}
                </div>
                <div className="outcome-tabs" aria-label="Seleziona il gruppo di risultati">
                  <button className={outcomeFilter === "PROBLEMS" ? "active" : ""}
                    onClick={() => changeOutcome("PROBLEMS")} type="button">Da correggere <span>{problemCount}</span></button>
                  <button className={outcomeFilter === "IMPROVEMENTS" ? "active" : ""}
                    onClick={() => changeOutcome("IMPROVEMENTS")} type="button">Miglioramenti <span>{improvementCount}</span></button>
                  <button className={outcomeFilter === "SCAN_NOTES" ? "active" : ""}
                    onClick={() => changeOutcome("SCAN_NOTES")} type="button">Note scansione <span>{scanNoteCount}</span></button>
                  <button className={outcomeFilter === "PASSED" ? "active" : ""}
                    onClick={() => changeOutcome("PASSED")} type="button">Verifiche OK <span>{passedCount}</span></button>
                  <button className={outcomeFilter === "ALL" ? "active" : ""}
                    onClick={() => changeOutcome("ALL")} type="button">Tutti <span>{findingGroups.length}</span></button>
                </div>
                <div className="filter-fields">
                  <label className="search-field">
                  <span aria-hidden="true">⌕</span>
                  <span className="sr-only">Cerca nei risultati</span>
                  <input value={search} onChange={(event) => setSearch(event.target.value)}
                    placeholder="Cerca problema, consiglio o URL" />
                  </label>
                  <label className="select-field">
                    <span>Categoria</span>
                    <select aria-label="Filtra per categoria" value={categoryFilter}
                      onChange={(event) => setCategoryFilter(event.target.value)}>
                      <option value="ALL">Tutte</option>
                      {categories.map((category) => <option key={category} value={category}>{categoryLabels[category] ?? category}</option>)}
                    </select>
                  </label>
                  {outcomeFilter === "PROBLEMS" && (
                    <label className="select-field">
                      <span>Priorità</span>
                      <select aria-label="Filtra per priorità" value={severityFilter}
                        onChange={(event) => setSeverityFilter(event.target.value)}>
                        <option value="ALL">Tutte</option>
                        {["CRITICAL", "HIGH", "MEDIUM", "LOW", "INFO"].map((severity) =>
                          <option key={severity} value={severity}>{severityLabels[severity]}</option>)}
                      </select>
                    </label>
                  )}
                </div>
              </div>

              <div className="finding-list">
                <div className="list-summary">
                  <strong>{filteredFindings.length} {filteredFindings.length === 1 ? "tipologia" : "tipologie"}</strong>
                  <span>Ordinati dalla priorità più alta</span>
                </div>
                {filteredFindings.length === 0 ? (
                  <div className="empty-state">
                    <strong>Nessun risultato corrisponde ai filtri.</strong>
                    <button type="button" onClick={clearSecondaryFilters}>Azzera filtri</button>
                  </div>
                ) : filteredFindings.map((group) => {
                  const finding = group.representative;
                  const isOpen = expanded === group.key;
                  const localized = localizeFinding(finding);
                  return (
                    <article className={`finding finding-${classificationTone(finding.classification)}`} key={group.key}>
                      <button className="finding-summary" type="button"
                        onClick={() => setExpanded(isOpen ? null : group.key)} aria-expanded={isOpen}>
                        <span className="finding-indicator" aria-hidden="true" />
                        <span className="finding-title">
                          <span className="finding-meta">
                            {resultGroupLabel(finding)}
                            <span>·</span>{categoryLabels[finding.category] ?? finding.category}
                            <span>·</span>{group.pageCount > 1 ? `${group.pageCount} pagine coinvolte` : finding.pageId ? "1 pagina coinvolta" : "Intero sito"}
                          </span>
                          <strong>{localized.titleSimple}</strong>
                          <small>{localized.recommendation}</small>
                        </span>
                        <span className="finding-badges">
                          {group.repeatedTemplate && <span className="template-badge">Problema ricorrente</span>}
                          <span className={`severity severity-${finding.severity.toLowerCase()}`}>{severityLabels[finding.severity] ?? finding.severity}</span>
                        </span>
                        <span className="expand-icon" aria-hidden="true">{isOpen ? "−" : "+"}</span>
                      </button>
                      {isOpen && (
                        <div className="finding-detail">
                          <div className="plain-explanation">
                            <div className="explanation-block">
                              <span>Cosa significa</span>
                              <p>{localized.descriptionSimple}</p>
                            </div>
                            <div className="explanation-block action-block">
                              <span>Cosa fare</span>
                              <p>{localized.recommendation}</p>
                            </div>
                            {group.affectedUrls.length > 0 && (
                              <div className="explanation-block">
                                <span>Link coinvolti ({group.affectedUrls.length})</span>
                                <div className="affected-url-list">
                                  {group.affectedUrls.map((affectedUrl) => (
                                    <a className="affected-url" href={affectedUrl} target="_blank" rel="noreferrer" key={affectedUrl}>
                                      {affectedUrl} <span aria-hidden="true">↗</span>
                                    </a>
                                  ))}
                                </div>
                              </div>
                            )}
                          </div>
                          <details className="technical-details">
                            <summary>Mostra dettagli tecnici ed evidenze ({group.evidence.length})</summary>
                            <code className="rule-id">Regola: {finding.ruleId}</code>
                            <dl className="finding-properties">
                              <div><dt>Classificazione tecnica</dt><dd>{classificationLabels[finding.classification] ?? finding.classification}</dd></div>
                              <div><dt>Impatto</dt><dd>{levelLabels[finding.impact] ?? finding.impact}</dd></div>
                              <div><dt>Sforzo</dt><dd>{effortLabels[finding.effort] ?? finding.effort}</dd></div>
                              <div><dt>Affidabilità</dt><dd>{levelLabels[finding.confidence] ?? finding.confidence}</dd></div>
                            </dl>
                            <div className="evidence-column">
                              {group.evidence.map((evidence, index) => (
                                <div className="evidence" key={`${evidence.observationId}-${index}`}>
                                  <div><span>{evidenceLabels[evidence.type] ?? evidence.type.replaceAll("_", " ")}</span>{evidence.redacted && <small>dati sensibili rimossi</small>}</div>
                                  {evidence.selector && <code>{evidence.selector}</code>}
                                  {evidence.excerpt && <pre>{evidence.excerpt}</pre>}
                                  {Object.keys(evidence.data).length > 0 && (
                                    <details><summary>Dati strutturati</summary><pre>{JSON.stringify(evidence.data, null, 2)}</pre></details>
                                  )}
                                </div>
                              ))}
                            </div>
                          </details>
                        </div>
                      )}
                    </article>
                  );
                })}
              </div>
            </>
          )}
        </section>
      )}

      <footer>
        <span>SiteProbe</span>
        <span>Analisi basata su evidenze · WP4 Crawler</span>
      </footer>
    </main>
  );
}

function Metric({ value, label, detail, tone }: { value: number; label: string; detail: string; tone?: "danger" | "good" }) {
  return (
    <div className={`metric ${tone ? `metric-${tone}` : ""}`}>
      <strong>{value}</strong>
      <span>{label}</span>
      <small>{detail}</small>
    </div>
  );
}
