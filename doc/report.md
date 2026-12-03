# Assignment #02 — Simulazione N-Body concorrente

Concurrent Systems, a.a. 2026-2027 — ISI LM, UNIBO Cesena

**Autori:** <!-- DA COMPLETARE: nome, cognome e matricola di ciascun componente del gruppo -->

---

## 1. Introduzione

L'obiettivo dell'assignment è sviluppare versioni concorrenti della simulazione N-Body fornita in forma sequenziale (`sisco.ass02.common.n_body_seq`). Sono state realizzate:

- **step 1** (senza GUI, orientato alle prestazioni):
  - una versione basata su **programmazione multithread con platform thread** e monitor scritti da noi (`sisco.ass02.mt`);
  - una versione **task-based** basata sull'**Executor Framework** di Java (`sisco.ass02.exec`);
- **step 2**: una **GUI** che visualizza ogni step della simulazione e permette di avviarla, sospenderla, eseguirla passo-passo e fermarla (`sisco.ass02.gui`).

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
| `sisco.ass02.common.n_body_seq` | versione sequenziale fornita (modello dei corpi, fisica, GUI originale) |
| `sisco.ass02.common` | contratto comune: `SimulationEngine`, `BodyView`, `SimulationController`, `SimulationListener`, `SimulationState`, `SimulationConfig` |
| `sisco.ass02.mt` | versione multithread: `MultiThreadedEngine`, `Worker`, `Barrier`, `BarrierImpl` |
| `sisco.ass02.exec` | versione task-based: `ExecutorEngine` |
| `sisco.ass02.gui` | GUI: `SimulationFrame`, `BodiesPanel`, `DefaultSimulationController`, `GuiMain` |
| `sisco.ass02.bench` | `BenchmarkMain`: misura delle prestazioni delle tre versioni |

Entrambi i motori implementano l'interfaccia `SimulationEngine` (`step()`, `runSteps(m)`, `getBodies()`, `getVirtualTime()`, `shutdown()`), quindi benchmark e GUI possono usarli in modo intercambiabile. Lo stato dei corpi è esposto all'esterno solo tramite l'interfaccia in sola lettura `BodyView`. La fisica non è stata duplicata: entrambi i motori riusano il calcolo della forza della versione sequenziale (`NBodySimulation.computeTotalGForceOnBody`).

![Diagramma delle classi](img/class-diagram.png)
<!-- FOTO DA AGGIUNGERE: doc/img/class-diagram.png — diagramma delle classi con i package common, mt, exec, gui
     (interfacce SimulationEngine / SimulationController / SimulationListener / BodyView, i due motori,
     Worker e BarrierImpl, controller e view). Si può generare da IntelliJ: tasto destro sul package
     sisco.ass02 -> Diagrams -> Show Diagram, poi esporta come immagine. -->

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
`shutdown()` interrompe i worker, che sono sospesi sulla barriera START e terminano ricevendo `InterruptedException`, e ne attende la terminazione con `join()`. Il metodo deve essere invocato dal thread che esegue gli step, quando nessuno step è in corso (nella GUI lo fa il thread di simulazione all'uscita dal proprio ciclo); dopo `shutdown()` il motore non può più essere usato.

---

## 5. Versione task-based — `sisco.ass02.exec`

`ExecutorEngine` utilizza un `ExecutorService` a pool fisso (`Executors.newFixedThreadPool(numThreads)`), creato una sola volta. Ad ogni step:

1. **fase 1**: i corpi vengono suddivisi in `min(numThreads, N)` blocchi contigui (i primi blocchi ricevono un corpo in più se la divisione non è esatta); per ogni blocco viene creato un task (`Callable`) che calcola forze e velocità dei propri corpi. I task sono sottomessi con `invokeAll`, che restituisce solo quando **tutti** i task sono terminati: questo realizza il vincolo fase 1 → fase 2 senza barriere esplicite. I `Future` restituiti sono poi controllati per propagare al chiamante eventuali eccezioni dei task;
2. **fase 2**: il thread chiamante aggiorna le posizioni di tutti i corpi e incrementa il tempo virtuale. Questa fase ha costo O(N), trascurabile rispetto alla fase 1 (O(N²)), ed eseguirla nel thread chiamante evita un secondo ciclo di sottomissione e attesa dei task.

`shutdown()` invoca lo shutdown dell'executor, che termina i thread del pool.

**Scelte di progetto.**

- *Un pool creato una sola volta*: i thread del pool sono riutilizzati in tutti gli step; ad ogni step si creano solo i task, oggetti leggeri, e non nuovi thread.
- *`invokeAll` come punto di sincronizzazione*: il metodo blocca il chiamante finché tutti i task dello step non sono completati, quindi svolge lo stesso ruolo della barriera MID della versione multithread. Il ruolo delle barriere START ed END è svolto implicitamente dal fatto che il chiamante sottomette i task dello step successivo solo dopo aver aggiornato le posizioni. Non serve alcun meccanismo di sincronizzazione scritto a mano.
- *Un task per blocco, non per corpo*: con un task per corpo si avrebbero N task per step e il costo di gestione della coda dell'executor diventerebbe rilevante; con un task per thread il lavoro è già bilanciato, perché ogni corpo ha lo stesso costo.
- *Visibilità della memoria*: le garanzie *happens-before* dell'Executor Framework (le azioni di un task precedono il ritorno del relativo `Future.get()`, e le azioni precedenti alla sottomissione precedono l'esecuzione del task) assicurano che il chiamante veda le velocità calcolate dai task e che i task vedano le posizioni aggiornate nello step precedente.

**Confronto con la versione multithread.** Le due versioni hanno la stessa decomposizione (blocchi di corpi e due fasi per step) ma differiscono nel modo in cui è espressa la coordinazione: nella versione multithread i worker sono thread di lunga durata che si sincronizzano esplicitamente tramite un monitor scritto da noi; nella versione task-based il ciclo di vita dei thread e la sincronizzazione sono delegati all'executor, e il codice risulta più breve. Il prezzo è la creazione e l'attesa dei task ad ogni step, il cui effetto è misurato nella sezione 9.

---

## 6. GUI — `sisco.ass02.gui`

### 6.1 Struttura
L'architettura segue lo schema Model-View-Controller:

- **Model**: il motore di simulazione (`SimulationEngine`), uno qualsiasi dei due motori concorrenti (in `GuiMain` viene usato `ExecutorEngine`);
- **View**: `SimulationFrame` (finestra con i pulsanti Start, Pause, Step e Stop, che corrispondono ai comandi richiesti: avvio, sospensione, esecuzione passo-passo e arresto, e una barra con stato, numero di step e tempo virtuale) e `BodiesPanel` (disegno dei corpi). La view implementa `SimulationListener` ed è notificata al termine di ogni step;
- **Controller**: `DefaultSimulationController`, che possiede un thread dedicato all'esecuzione della simulazione (`simulation-loop-thread`).

![GUI della simulazione](img/gui.png)
<!-- FOTO DA AGGIUNGERE: doc/img/gui.png — screenshot della finestra mentre la simulazione è in esecuzione
     (lanciare sisco.ass02.gui.GuiMain, premere Start, fare lo screenshot con la barra di stato visibile). -->

### 6.2 Il controller come monitor
Lo stato della simulazione (`IDLE`, `RUNNING`, `PAUSED`, `STOPPED`) e la richiesta di step singolo sono protetti da un lock; i metodi invocati dall'EDT (`start`, `pause`, `stepOnce`, `stop`; `start` da `PAUSED` fa ripartire la simulazione) aggiornano lo stato in mutua esclusione e notificano il thread di simulazione con `notifyAll()`. Il thread di simulazione esegue il ciclo:

```
loop:
  synchronized (lock):
    while (stato == PAUSED && !stepRichiesto) wait()
    stepRichiesto = false
    if (stato == STOPPED) esci
  engine.step()                      // fuori dal lock
  snapshot = copia di engine.getBodies()
  listener.onStepCompleted(snapshot, vt, stepNumber)
finally:
  stato = STOPPED
  engine.shutdown()
```

- In pausa il thread di simulazione è sospeso nel monitor, senza attesa attiva.
- `engine.step()` viene eseguito **fuori dal lock**, così i comandi dell'utente non vengono mai bloccati da uno step in corso.
- Lo step singolo, richiesto da `IDLE` o `PAUSED`, esegue esattamente uno step e lascia la simulazione in `PAUSED`.
- `engine.shutdown()` è invocato dal thread di simulazione all'uscita dal ciclo, mai dall'EDT: in questo modo non può mai interrompere uno step in corso. L'unica eccezione è `stop()` da `IDLE`: il thread di simulazione non è mai partito, quindi non c'è alcuno step in corso e lo shutdown viene eseguito direttamente.
- `STOPPED` è uno stato finale: dopo `stop()` la simulazione non può essere riavviata (per una nuova simulazione si riavvia il programma).

Transizioni di stato del controller:

| Stato | `start` | `pause` | `stepOnce` | `stop` |
|---|---|---|---|---|
| `IDLE` | → `RUNNING` (crea il thread di simulazione) | — | → `PAUSED` (crea il thread ed esegue uno step) | → `STOPPED` |
| `RUNNING` | — | → `PAUSED` | — | → `STOPPED` |
| `PAUSED` | → `RUNNING` | — | esegue uno step, resta `PAUSED` | → `STOPPED` |
| `STOPPED` | — | — | — | — |

I comandi non ammessi in uno stato vengono ignorati; la view abilita solo i pulsanti corrispondenti ai comandi ammessi.

### 6.3 Interazione con l'EDT
L'EDT esegue soltanto la gestione dei pulsanti (operazioni brevi sul monitor) e il disegno, quindi la GUI resta reattiva anche con un numero elevato di corpi. Al termine di ogni step il controller crea una **copia immutabile** dello stato dei corpi (`BodySnapshot`) e la passa alla view. Poiché l'EDT legge solo la copia, non può osservare stati parziali mentre il motore calcola lo step successivo.

Per rispettare il requisito di visualizzare **ogni** step, la view esegue l'aggiornamento con `SwingUtilities.invokeAndWait` e ridisegna il pannello con `paintImmediately`: il thread di simulazione resta sospeso finché lo step non è stato disegnato, e solo dopo calcola lo step successivo. Con `invokeLater` e `repaint()` questo non sarebbe garantito, perché Swing accorpa più richieste di `repaint()` ravvicinate in un unico disegno e alcuni step non verrebbero mai mostrati. L'attesa non introduce rischi di deadlock: il controller notifica la view fuori dal proprio lock, per cui l'EDT può sempre eseguire i comandi dell'utente (in particolare `pause` e `stop`) mentre il thread di simulazione attende. Il prezzo è che, nella versione con GUI, la velocità della simulazione è limitata da quella del disegno, il che è coerente con lo scopo di questa versione (le prestazioni sono valutate solo nella versione senza GUI).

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
<!-- FOTO DA AGGIUNGERE: doc/img/ltsa-sim-safety.png — in LTSA aprire doc/nbody.lts, Build -> Compile,
     selezionare SIM, Check -> Safety; screenshot della finestra di output ("No deadlocks/errors"). -->

![LTSA — progress check di SIM](img/ltsa-sim-progress.png)
<!-- FOTO DA AGGIUNGERE: doc/img/ltsa-sim-progress.png — con SIM selezionato, Check -> Progress;
     screenshot della finestra di output ("No progress violations detected"). -->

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
JPF termina con **no errors detected**: in nessuna interleaving dei thread si verificano deadlock, data race o risultati diversi da quelli sequenziali.
Spazio degli stati esplorato: 10762 stati nuovi, 17286 visitati, 5 stati finali.

Esecuzione (container Docker con JPF, cartella `src/jpf` montata su `/sisco-jpf`):
```
javac -d classes sisco/jpf/TestNBodyMT.java
java -jar /opt/jpf/jpf-core/build/RunJPF.jar sisco/jpf/TestNBodyMT.jpf
```

---

## 9. Prestazioni

### 9.1 Metodologia
- Macchina: Apple M4, 10 core (4 *performance* + 6 *efficiency*), Java 17.
- Corpi generati con seed fisso, M = 50 step, N ∈ {500, 1000, 2000, 5000}.
- Numero di thread: 1, 2, 4, 6, 8, 10, 12, 16.
- Ogni configurazione viene eseguita una volta per il warm-up della JIT e poi 3 volte; si riporta la mediana dei tempi (`System.nanoTime()`).
- Tutte le misure sono prodotte da `BenchmarkMain`, che esegue nella stessa sessione la versione sequenziale, quella multithread e quella con Executor.
- Speedup $S = T_{seq} / T_{N}$, efficienza $E = S / N$ con N numero di thread.

### 9.2 Versione multithread
Speedup rispetto alla versione sequenziale:

| N | T sequenziale (ms) | 1 thread | 2 thread | 4 thread | 8 thread | 10 thread | 12 thread |
|---|---|---|---|---|---|---|---|
| 500 | 37.9 | 1.10× | 2.09× | 2.53× | 2.64× | 2.11× | 2.41× |
| 1000 | 133.2 | 1.10× | 2.09× | 3.70× | 3.87× | 3.78× | 3.99× |
| 2000 | 538.5 | 1.06× | 1.97× | 3.84× | 4.87× | 4.86× | 5.28× |
| 5000 | 3498.5 | 1.09× | 2.12× | 4.06× | 4.92× | 5.22× | 5.24× |

### 9.3 Versione task-based
Il numero di thread è la dimensione del pool dell'`ExecutorEngine`.

| N | T sequenziale (ms) | 1 thread | 2 thread | 4 thread | 8 thread | 10 thread | 12 thread |
|---|---|---|---|---|---|---|---|
| 500 | 37.9 | 0.82× | 1.84× | 2.71× | 2.50× | 2.23× | 2.50× |
| 1000 | 133.2 | 1.11× | 2.07× | 3.80× | 4.61× | 4.46× | 4.64× |
| 2000 | 538.5 | 1.06× | 1.98× | 3.76× | 4.87× | 4.98× | 5.16× |
| 5000 | 3498.5 | 1.08× | 2.10× | 3.87× | 4.89× | 5.05× | 5.29× |

I dati completi (tempi, speedup ed efficienza per ogni configurazione, comprese 6 e 16 thread) sono in `doc/bench.csv`.

### 9.4 Confronto e scalabilità

![Speedup al variare del numero di thread](img/speedup.svg)

![Efficienza al variare del numero di thread](img/efficiency.svg)

Considerazioni:

- con un solo thread il tempo è comparabile a quello sequenziale: il costo della coordinazione è trascurabile rispetto al calcolo delle forze (con N = 500 la versione con Executor è più lenta, perché il costo di creazione e attesa dei task ad ogni step pesa su un lavoro ridotto);
- fino a 4 thread lo speedup è quasi lineare (efficienza ≈ 0.95 con N ≥ 1000), in corrispondenza dei 4 core *performance* del processore;
- oltre i 4 thread vengono impiegati anche i core *efficiency*, meno potenti: lo speedup continua a crescere ma più lentamente e l'efficienza diminuisce; il massimo ottenuto è circa 5.3× con 12 thread e N ≥ 2000;
- oltre il numero di core (10) non si ottengono miglioramenti significativi;
- con N piccolo (500) il lavoro per step è ridotto e il costo di sincronizzazione pesa di più: lo speedup si ferma intorno a 2.5–2.9×, già con 4–6 thread;
- le due versioni concorrenti hanno lo stesso andamento e, con N ≥ 2000, prestazioni praticamente equivalenti: le differenze sono dello stesso ordine della variabilità tra esecuzioni. Il fattore limitante è quindi l'architettura del processore, non il meccanismo di coordinazione scelto (barriera o `invokeAll`).

---

## 10. Conclusioni

Sono state realizzate due versioni concorrenti della simulazione N-Body, una multithread con platform thread e una task-based con l'Executor Framework, e una GUI che permette di controllarla e di visualizzarne ogni step.

- **Correttezza.** L'analisi delle dipendenze ha individuato due vincoli di sincronizzazione per step (fase 1 → fase 2 e fase 2 → step successivo). Nella versione multithread sono realizzati da un monitor barriera ciclico scritto da noi, attraversato tre volte per step; nella versione task-based da `invokeAll`. Il modello FSP verificato con LTSA mostra che il protocollo rispetta la separazione delle fasi, è privo di deadlock e garantisce l'avanzamento della simulazione; JPF, applicato a una versione semplificata del programma, non trova deadlock, data race né risultati diversi da quelli sequenziali.
- **Prestazioni.** Entrambe le versioni migliorano rispetto alla versione sequenziale, con speedup quasi lineare fino a 4 thread e un massimo di circa 5.3× sulla macchina usata. La scalabilità è limitata dall'architettura eterogenea del processore (4 core *performance* e 6 *efficiency*) e, con pochi corpi, dal costo della sincronizzazione rispetto al lavoro utile di ogni step. Le due versioni hanno prestazioni equivalenti per N grande.
- **Confronto tra i due approcci.** La versione multithread richiede di gestire esplicitamente il ciclo di vita dei thread, la sincronizzazione e la terminazione, ma mantiene i worker attivi per tutta la simulazione; la versione task-based delega questi aspetti all'executor e risulta più semplice, al costo di creare nuovi task ad ogni step, che pesa solo quando il lavoro per step è ridotto.
- **GUI.** La separazione tra EDT e thread di simulazione, il controller realizzato come monitor e il passaggio alla view di una copia dello stato permettono di visualizzare ogni step mantenendo la GUI reattiva ai comandi dell'utente.

**Limiti.** Le misure sono state effettuate su una sola macchina; il modello FSP e la verifica con JPF considerano un numero ridotto di thread e di corpi per contenere lo spazio degli stati, e garantiscono quindi la correttezza del protocollo di sincronizzazione più che dell'intero programma.
