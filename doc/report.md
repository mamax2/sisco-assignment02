# Assignment #02 — Simulazione N-Body concorrente

Concurrent Systems, a.a. 2026-2027 — ISI LM, UNIBO Cesena

<!-- Autori: inserire nomi, cognomi e matricole -->

---

## 1. Introduzione

L'obiettivo dell'assignment è sviluppare versioni concorrenti della simulazione N-Body fornita in forma sequenziale (`sisco.ass02.n_body_seq`). Sono state realizzate:

- **step 1** (senza GUI, orientato alle prestazioni):
  - una versione basata su **programmazione multithread con platform thread** e monitor scritti da noi (`sisco.ass02.mt`);
  - una versione **task-based** basata sull'**Executor Framework** di Java (`sisco.ass02.exec`);
- **step 2**: una **GUI** che visualizza la simulazione e permette di avviarla, sospenderla, riprenderla, eseguirla passo-passo e fermarla (`sisco.ass02.gui`).

Il comportamento della versione multithread è stato modellato in **FSP** e verificato con **LTSA**; il programma (in versione semplificata) è stato verificato con **Java PathFinder**. Infine sono riportati i test di prestazione rispetto alla versione sequenziale.

Parametri comuni a tutte le versioni (`sisco.ass02.common.SimulationConfig`): passo temporale `dt = 0.01` (come nello pseudo-codice del testo; anche `NBodySimulation` è stata allineata a questo valore), seed fisso `42` per la generazione casuale dei corpi, così che tutte le versioni partano dagli stessi dati e i risultati siano confrontabili.

---

## 2. Analisi del problema

### 2.1 Decomposizione
Ad ogni step, per ogni corpo `b[i]` occorre calcolare la forza totale esercitata dagli altri corpi, quindi l'accelerazione e la nuova velocità; successivamente si aggiornano le posizioni e il tempo virtuale. Il costo di uno step è O(N²) ed è dominato dal calcolo delle forze.

Il problema si presta a una **decomposizione sui dati**: l'insieme dei corpi viene partizionato in blocchi e ogni blocco può essere elaborato indipendentemente dagli altri. In termini di classi concettuali si tratta di *result parallelism*: ogni attività produce una parte del risultato (il nuovo stato dei corpi del proprio blocco).

### 2.2 Dipendenze
Ogni step è composto da due fasi con dipendenze diverse:

| Fase | Legge | Scrive |
|---|---|---|
| 1. forze e velocità | posizioni di **tutti** i corpi, masse | velocità del corpo elaborato |
| 2. posizioni | velocità del corpo elaborato | posizione del corpo elaborato |

Ne derivano due vincoli di sincronizzazione:

- **fase 1 → fase 2 (stesso step)**: nessuna posizione può essere aggiornata finché *tutti* i calcoli delle forze dello step non sono terminati; altrimenti un'attività potrebbe leggere la posizione già aggiornata di un corpo, ottenendo forze inconsistenti (race condition sui dati);
- **fase 2 → fase 1 (step successivo)**: lo step `t+1` può iniziare solo quando tutte le posizioni dello step `t` sono state aggiornate.

All'interno di ciascuna fase, invece, non ci sono conflitti: ogni corpo viene scritto da una sola attività e i campi scritti in una fase (velocità nella fase 1, posizioni nella fase 2) non sono letti da altre attività nella stessa fase. Per questo motivo non è necessario un meccanismo di *double buffering*: sono sufficienti dei punti di sincronizzazione tra le fasi. Rispettando questi vincoli, e mantenendo lo stesso ordine di somma delle forze, ogni versione concorrente produce risultati **identici bit per bit** alla versione sequenziale.

### 2.3 Granularità
Creare un'attività per ogni corpo renderebbe il costo di coordinamento non trascurabile rispetto al lavoro utile (soprattutto con N piccolo). In entrambe le versioni si usa quindi una granularità a **blocchi contigui di corpi**, in numero pari al numero di thread disponibili. Il carico per corpo è uniforme (ogni corpo interagisce con tutti gli altri), quindi una partizione statica in blocchi di uguale dimensione è sufficiente a bilanciare il lavoro.

### 2.4 Interazione con l'utente
Nella versione con GUI la simulazione non deve bloccare l'Event Dispatch Thread (EDT) di Swing, e la GUI non deve leggere lo stato dei corpi mentre il motore lo sta modificando. I comandi dell'utente (start, pausa, step, stop) devono inoltre essere coordinati con il thread che esegue la simulazione.

---

## 3. Architettura generale

Il progetto è organizzato nei seguenti package:

| Package | Contenuto |
|---|---|
| `sisco.ass02.n_body_seq` | versione sequenziale fornita (modello dei corpi, fisica, GUI originale) |
| `sisco.ass02.common` | contratto comune: `SimulationEngine`, `BodyView`, `SimulationController`, `SimulationListener`, `SimulationState`, `SimulationConfig` |
| `sisco.ass02.mt` | versione multithread: `MultiThreadedEngine`, `Worker`, `Barrier`, `BarrierImpl` |
| `sisco.ass02.exec` | versione task-based: `ExecutorEngine` |
| `sisco.ass02.gui` | GUI: `SimulationFrame`, `BodiesPanel`, `DefaultSimulationController`, `GuiMain` |
| `sisco.ass02.bench` | programmi di misura delle prestazioni |

Entrambi i motori implementano l'interfaccia `SimulationEngine` (`step()`, `runSteps(m)`, `getBodies()`, `getVirtualTime()`, `shutdown()`), quindi benchmark e GUI possono usarli in modo intercambiabile. Lo stato dei corpi è esposto all'esterno solo tramite l'interfaccia in sola lettura `BodyView`. La fisica non è stata duplicata: entrambi i motori riusano il calcolo della forza della versione sequenziale (`NBodySimulation.computeTotalGForceOnBody`).

![Diagramma delle classi](img/class-diagram.png)
<!-- inserire il diagramma delle classi/componenti in doc/img/class-diagram.png -->

---

## 4. Versione multithread — `sisco.ass02.mt`

### 4.1 Struttura
Si adotta un'architettura **master-workers**, mantenendo una netta separazione tra componenti attivi e passivi:

- **Worker** (`Worker extends Thread`, componenti attivi): ogni worker è responsabile di un blocco contiguo di corpi `[from, to)`. I worker sono creati una sola volta, alla costruzione del motore, e restano attivi per tutta la simulazione, evitando il costo di creazione dei thread ad ogni step. Non espongono metodi pubblici: interagiscono con il resto del sistema esclusivamente tramite la barriera.
- **Master**: è il thread che invoca `MultiThreadedEngine.step()` (il thread principale nei benchmark, il thread di simulazione del controller nella GUI).
- **Barriera** (`Barrier` / `BarrierImpl`, componente passivo): monitor che coordina master e worker. Non vengono usate le utility di sincronizzazione di `java.util.concurrent`.

### 4.2 Comportamento
Master e worker (in totale `nWorkers + 1` partecipanti) attraversano la stessa barriera tre volte per ogni step:

```
master: step()                          worker: run()
                                          loop:
  hitAndWaitAll()   // START               hitAndWaitAll()   // START
                                           fase 1 sul proprio blocco
  hitAndWaitAll()   // MID                 hitAndWaitAll()   // MID
                                           fase 2 sul proprio blocco
  hitAndWaitAll()   // END                 hitAndWaitAll()   // END
  vt = vt + dt
```

- **START**: i worker attendono che il master richieda un nuovo step. Se nessuno invoca `step()` (ad esempio con la GUI in pausa) i worker restano sospesi nel monitor senza consumare CPU.
- **MID**: realizza il vincolo fase 1 → fase 2: nessun worker aggiorna una posizione prima che tutti abbiano completato il calcolo delle velocità.
- **END**: realizza il vincolo fase 2 → step successivo; quando `step()` ritorna lo stato di tutti i corpi è consistente e può essere letto tramite `getBodies()`.

### 4.3 Il monitor `BarrierImpl`
La barriera è una barriera **ciclica** (riutilizzabile) realizzata come monitor Java (`synchronized`, `wait`, `notifyAll`):

```java
public synchronized void hitAndWaitAll() throws InterruptedException {
    int myGen = generation;
    nArrived++;
    if (nArrived == nParticipants) {
        nArrived = 0;
        generation++;
        notifyAll();
    } else {
        while (myGen == generation) {
            wait();
        }
    }
}
```

- L'ultimo thread che arriva azzera il contatore, passa al giro successivo (`generation++`) e risveglia tutti gli altri.
- L'attesa è racchiusa in un ciclo `while`, perché i monitor Java adottano la disciplina **Signal-and-Continue**: il thread risvegliato deve ricontrollare la condizione al momento della ripresa (il ciclo gestisce anche gli *spurious wakeup*).
- Il contatore di generazione rende la barriera riutilizzabile: un thread veloce che rientra subito nella barriera per il giro successivo non può essere confuso con i thread che stanno ancora uscendo dal giro precedente.

**Visibilità della memoria.** I campi dei corpi non sono `volatile` né protetti da lock. La correttezza è garantita dalla relazione *happens-before* stabilita dal monitor: tutte le scritture effettuate da un thread prima di entrare nella barriera sono visibili agli altri thread dopo che ne sono usciti.

### 4.4 Terminazione
`shutdown()` interrompe i worker, che sono sospesi sulla barriera START e terminano ricevendo `InterruptedException`, e ne attende la terminazione con `join()`. Il metodo deve essere invocato dal thread che esegue gli step, quando nessuno step è in corso (nella GUI lo fa il thread di simulazione all'uscita dal proprio ciclo); invocare `step()` dopo `shutdown()` produce un `IllegalStateException` invece di un blocco indefinito.

---

## 5. Versione task-based — `sisco.ass02.exec`

`ExecutorEngine` utilizza un `ExecutorService` a pool fisso (`Executors.newFixedThreadPool(numThreads)`), creato una sola volta. Ad ogni step:

1. **fase 1**: i corpi vengono suddivisi in `min(numThreads, N)` blocchi contigui (i primi blocchi ricevono un corpo in più se la divisione non è esatta); per ogni blocco viene creato un task (`Callable`) che calcola forze e velocità dei propri corpi. I task sono sottomessi con `invokeAll`, che restituisce solo quando **tutti** i task sono terminati: questo realizza il vincolo fase 1 → fase 2 senza barriere esplicite. I `Future` restituiti sono poi controllati per propagare eventuali eccezioni dei task (in tal caso i task rimanenti vengono cancellati);
2. **fase 2**: il thread chiamante aggiorna le posizioni di tutti i corpi e incrementa il tempo virtuale. Questa fase ha costo O(N), trascurabile rispetto alla fase 1 (O(N²)), ed eseguirla nel thread chiamante evita un secondo ciclo di sottomissione e attesa dei task.

`shutdown()` invoca lo shutdown dell'executor.

<!-- eventuale integrazione: perché invokeAll, scelta del numero di task, confronto con la versione multithread -->

---

## 6. GUI — `sisco.ass02.gui`

### 6.1 Struttura
L'architettura segue lo schema Model-View-Controller:

- **Model**: il motore di simulazione (`SimulationEngine`), uno qualsiasi dei due motori concorrenti (in `GuiMain` viene usato `ExecutorEngine`);
- **View**: `SimulationFrame` (finestra con i pulsanti Start, Pause, Resume, Step, Stop e una barra di stato) e `BodiesPanel` (disegno dei corpi). La view implementa `SimulationListener` ed è notificata al termine di ogni step;
- **Controller**: `DefaultSimulationController`, che possiede un thread dedicato all'esecuzione della simulazione (`simulation-loop-thread`).

![GUI della simulazione](img/gui.png)
<!-- inserire uno screenshot della GUI in doc/img/gui.png -->

### 6.2 Il controller come monitor
Lo stato della simulazione (`IDLE`, `RUNNING`, `PAUSED`, `STOPPED`) e la richiesta di step singolo sono protetti da un lock; i metodi invocati dall'EDT (`start`, `pause`, `resume`, `stepOnce`, `stop`) aggiornano lo stato in mutua esclusione e notificano il thread di simulazione con `notifyAll()`. Il thread di simulazione esegue il ciclo:

```
loop:
  synchronized (lock):
    while (stato != RUNNING && stato != STOPPED && !stepRichiesto) wait()
    if (stato == STOPPED) esci
  engine.step()                      // fuori dal lock
  snapshot = copia di engine.getBodies()
  listener.onStepCompleted(snapshot, vt, stepNumber)
finally: engine.shutdown()
```

- In pausa il thread di simulazione è sospeso nel monitor, senza attesa attiva.
- `engine.step()` viene eseguito **fuori dal lock**, così i comandi dell'utente non vengono mai bloccati da uno step in corso.
- Lo step singolo, richiesto da `IDLE` o `PAUSED`, esegue esattamente uno step e lascia la simulazione in `PAUSED`.
- `engine.shutdown()` è invocato dal thread di simulazione all'uscita dal ciclo, mai dall'EDT: in questo modo non può mai interrompere uno step in corso.

![Diagramma degli stati del controller](img/controller-states.png)
<!-- opzionale: diagramma degli stati IDLE / RUNNING / PAUSED / STOPPED -->

### 6.3 Interazione con l'EDT
L'EDT esegue soltanto la gestione dei pulsanti (operazioni brevi sul monitor) e il disegno, quindi la GUI resta reattiva anche con un numero elevato di corpi. Al termine di ogni step il controller crea una **copia immutabile** dello stato dei corpi (`BodySnapshot`) e la passa alla view; la view aggiorna i componenti grafici tramite `SwingUtilities.invokeLater`. Poiché l'EDT legge solo la copia, non può osservare stati parziali mentre il motore calcola lo step successivo.

---

## 7. Modello FSP del comportamento

Il modello (`doc/nbody.lts`) descrive la versione multithread con 2 worker e il master. I thread e il monitor barriera sono rappresentati come processi FSP:

```
const NW = 2              // numero di worker
const NP = NW + 1         // partecipanti alla barriera (worker + master)
range W = 1..NW
range P = 0..NW           // p[0] = master, p[1..NW] = worker

BARRIER = B[0],
B[c:0..NP-1] = ( when (c < NP-1)  p[i:P].arrive -> B[c+1]
               | when (c == NP-1) p[i:P].arrive -> release -> B[0] ).

WORKER(I=1) = ( p[I].arrive -> release            // START
              -> w[I].computeVel
              -> p[I].arrive -> release            // MID
              -> w[I].updatePos
              -> p[I].arrive -> release            // END
              -> WORKER ).

MASTER = ( p[0].arrive -> release -> p[0].arrive -> release
         -> p[0].arrive -> release -> advanceVt -> MASTER ).
```

- `BARRIER` modella `BarrierImpl`: conta gli arrivi (`p[i].arrive`) e, quando arriva l'ultimo partecipante, abilita l'azione `release`. `release` è un'azione **condivisa** da tutti i processi (sincronizzazione multi-party): può avvenire solo quando tutti i partecipanti sono pronti ad eseguirla, ed è il punto in cui tutti vengono sbloccati insieme.
- `WORKER(I)` alterna le due fasi tra le barriere START, MID ed END; `MASTER` attraversa le tre barriere e poi fa avanzare il tempo virtuale.

### 7.1 Proprietà
**Safety — corretta separazione delle fasi.** In ogni step nessun worker deve aggiornare le posizioni finché tutti i worker non hanno calcolato le velocità:

```
property PHASES = Q[0][0],
Q[c:0..NW][u:0..NW] = ( when (c < NW && u == 0)   w[W].computeVel -> Q[c+1][0]
                      | when (c == NW && u < NW)  w[W].updatePos  -> Q[c][u+1]
                      | when (c == NW && u == NW) w[W].computeVel -> Q[1][0] ).
```
dove `c` conta i `computeVel` e `u` gli `updatePos` dello step corrente.

**Safety — assenza di deadlock**, verificata dalla *safety check* di LTSA.

**Liveness — avanzamento della simulazione.** In ogni esecuzione infinita il tempo virtuale avanza infinite volte:
```
progress STEP = {advanceVt}
```

Il sistema verificato è la composizione `||SIM = (BARRIER || forall[i:W] WORKER(i) || MASTER || PHASES)`.

### 7.2 Risultati
Le verifiche con LTSA su `SIM` non riportano violazioni: la proprietà `PHASES` è rispettata, non ci sono deadlock e la proprietà di progresso `STEP` è soddisfatta.

![LTSA — safety check di SIM](img/ltsa-sim-safety.png)
<!-- screenshot di Check -> Safety su SIM -->

![LTSA — progress check di SIM](img/ltsa-sim-progress.png)
<!-- screenshot di Check -> Progress su SIM -->

Come controprova è stata verificata la variante `SIM_NOMID`, in cui i worker non attraversano la barriera MID (e il master attraversa di conseguenza solo due barriere per step). In questo caso LTSA trova una violazione di `PHASES`: esiste una traccia in cui un worker esegue `updatePos` mentre un altro worker non ha ancora eseguito `computeVel`. La barriera MID è quindi necessaria.

![LTSA — violazione di PHASES in SIM_NOMID](img/ltsa-nomid-safety.png)
<!-- screenshot di Check -> Safety su SIM_NOMID, con la traccia della violazione -->

---

## 8. Verifica con Java PathFinder

### 8.1 Programma verificato
JPF è stato applicato a una versione semplificata della versione multithread (`src/jpf/sisco/jpf/TestNBodyMT.java`), per contenere l'esplosione dello spazio degli stati:

- 2 corpi, 2 worker più il master, 1 step;
- stato dei corpi rappresentato con array di `double` invece degli oggetti `Body`, `P2d`, `V2d`;
- stessa implementazione della barriera (`BarrierImpl`) e stesso protocollo START / MID / END della versione completa;
- i worker eseguono un numero fisso di step e poi terminano, invece di attendere l'interruzione;
- al termine il programma confronta lo stato finale con quello calcolato sequenzialmente e lancia un `AssertionError` se sono diversi.

Configurazione (`TestNBodyMT.jpf`):
```
target = sisco.jpf.TestNBodyMT
classpath = /sisco-jpf/classes
listener = gov.nasa.jpf.listener.PreciseRaceDetector
report.console.property_violation = error,trace
```

JPF esplora tutte le possibili interleaving dei thread verificando l'assenza di deadlock e di eccezioni non gestite (quindi anche la correttezza del risultato, tramite l'asserzione); il listener `PreciseRaceDetector` segnala eventuali data race.

### 8.2 Risultati
| Programma | Esito | Stati |
|---|---|---|
| `TestNBodyMT` (con barriera MID) | **no errors detected** | 12327 nuovi, 20197 visitati, 5 finali |
| `TestNBodyMTNoMid` (senza barriera MID) | **errore**: `AssertionError: body 1 differs from the sequential result` | errore trovato dopo 70 stati |

Per la versione completa del protocollo JPF non trova deadlock, data race né risultati diversi da quelli sequenziali in nessuna interleaving. Rimuovendo la barriera MID (argomento `nomid`, file `TestNBodyMTNoMid.jpf`), JPF produce un controesempio: una sequenza di esecuzione in cui un worker aggiorna la posizione del proprio corpo prima che l'altro worker abbia terminato di leggerla per il calcolo della forza. L'output completo, comprese le tracce, è in `doc/jpf-output/`.

![Output di JPF](img/jpf-results.png)
<!-- opzionale: screenshot dell'output di JPF -->

Esecuzione (container Docker con JPF, cartella `src/jpf` montata su `/sisco-jpf`):
```
javac -d classes sisco/jpf/TestNBodyMT.java
java -jar /opt/jpf/jpf-core/build/RunJPF.jar sisco/jpf/TestNBodyMT.jpf
java -jar /opt/jpf/jpf-core/build/RunJPF.jar sisco/jpf/TestNBodyMTNoMid.jpf
```

---

## 9. Prestazioni

### 9.1 Metodologia
- Macchina: Apple M4, 10 core (4 *performance* + 6 *efficiency*), Java 17.
- Corpi generati con seed fisso, M = 50 step, N ∈ {500, 1000, 2000, 5000}.
- Numero di thread: 1, 2, 4, 6, 8, 10, 12, 16.
- Ogni configurazione viene eseguita una volta per il warm-up della JIT e poi 3 volte; si riporta la mediana dei tempi (`System.nanoTime()`).
- Ad ogni esecuzione si verifica che lo stato finale coincida esattamente con quello della versione sequenziale.
- Speedup $S = T_{seq} / T_{N}$, efficienza $E = S / N$ con N numero di thread.

### 9.2 Versione multithread
<!-- aggiornare con i dati di doc/bench-mt.csv rieseguiti con il computer collegato all'alimentazione -->

| N | T sequenziale (ms) | 1 thread | 2 thread | 4 thread | 8 thread | 10 thread | 12 thread |
|---|---|---|---|---|---|---|---|
| 500 | 39.6 | 1.14× | 2.20× | 3.67× | 3.18× | 2.96× | 2.96× |
| 1000 | 142.0 | 1.07× | 2.09× | 3.72× | 3.92× | 3.92× | 4.18× |
| 2000 | 566.0 | 1.06× | 2.07× | 3.57× | 4.69× | 4.80× | 5.00× |
| 5000 | 3550.5 | 1.06× | 2.14× | 3.51× | 4.66× | 4.60× | 4.90× |

Dati completi (tempi, speedup ed efficienza) in `doc/bench-mt.csv`.

### 9.3 Versione task-based
<!-- inserire la tabella analoga per ExecutorEngine -->

### 9.4 Confronto e scalabilità

![Speedup al variare del numero di thread](img/speedup.png)
<!-- grafico dello speedup: sequenziale, multithread ed executor, per ogni N -->

![Efficienza al variare del numero di thread](img/efficiency.png)
<!-- grafico dell'efficienza -->

Considerazioni sulla versione multithread:

- con un solo thread il tempo è comparabile a quello sequenziale: il costo delle tre barriere per step è trascurabile rispetto al calcolo delle forze;
- fino a 4 thread lo speedup è quasi lineare (efficienza ≈ 0.9), in corrispondenza dei 4 core *performance* del processore;
- oltre i 4 thread vengono impiegati anche i core *efficiency*, meno potenti: lo speedup continua a crescere ma più lentamente e l'efficienza diminuisce; il massimo ottenuto è circa 5× con N = 2000;
- con N piccolo (500) il lavoro per step è ridotto e il costo di sincronizzazione pesa di più: il valore migliore si ottiene con 4 thread;
- oltre 10 thread (più thread che core) non si ottengono miglioramenti.

<!-- aggiungere il confronto con la versione Executor -->

---

## 10. Conclusioni
<!-- sintesi finale: risultati ottenuti, confronto tra i due approcci, limiti -->

---

## Appendice — Esecuzione

```
mvn compile
java -cp target/classes sisco.ass02.gui.GuiMain            # GUI
java -cp target/classes sisco.ass02.bench.BenchmarkMT      # prestazioni versione multithread
java -cp target/classes sisco.ass02.bench.BenchmarkMain    # confronto sequenziale / multithread / executor
```

Il modello FSP (`doc/nbody.lts`) si apre con LTSA; il programma per JPF e i relativi file di configurazione sono in `src/jpf/sisco/jpf/`.
