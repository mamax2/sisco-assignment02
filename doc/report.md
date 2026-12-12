# Assignment #02 - Simulazione N-Body concorrente

Concurrent Systems, a.a. 2026-2027, ISI LM, UNIBO Cesena

**Autori:** Federica Guiducci, Sohail Mama

---

## 1. Analisi del problema

### 1.1 Decomposizione

In ogni step, per ogni corpo `b[i]` bisogna calcolare la forza totale che gli altri corpi esercitano su di lui, e da questa l'accelerazione e la nuova velocità. Dopo si aggiornano le posizioni e il tempo virtuale. Uno step costa O(N²) e quasi tutto il tempo se ne va nel calcolo delle forze.

Il problema si presta bene a una **decomposizione sui dati**: dividiamo i corpi in blocchi e ogni blocco si può elaborare per conto suo. Rispetto alle classi viste a lezione è un caso di _result parallelism_, perché ogni attività produce un pezzo del risultato, cioè il nuovo stato dei corpi del suo blocco.

### 1.2 Dipendenze

Ogni step ha due fasi, che leggono e scrivono cose diverse:

| Fase                | Legge                                 | Scrive                        |
| ------------------- | ------------------------------------- | ----------------------------- |
| 1. forze e velocità | posizioni di **tutti** i corpi, masse | velocità del corpo elaborato  |
| 2. posizioni        | velocità del corpo elaborato          | posizione del corpo elaborato |

Da qui vengono fuori due vincoli di sincronizzazione:

- **fase 1 → fase 2 (stesso step)**: non si può aggiornare nessuna posizione finché non sono finiti _tutti_ i calcoli delle forze dello step. Se no un'attività rischia di leggere la posizione già aggiornata di un altro corpo e calcolare forze sbagliate (una race condition sui dati);
- **fase 2 → fase 1 (step successivo)**: lo step `t+1` parte solo quando tutte le posizioni dello step `t` sono state aggiornate.

Dentro una singola fase invece non ci sono conflitti: ogni corpo lo scrive una sola attività, e quello che si scrive in una fase (le velocità nella fase 1, le posizioni nella fase 2) nessun altro lo legge nella stessa fase. Per questo non ci serve il _double buffering_, bastano dei punti di sincronizzazione tra una fase e l'altra. Se si rispettano questi vincoli e si sommano le forze nello stesso ordine, ogni versione concorrente dà risultati **identici bit per bit** a quella sequenziale.

### 1.3 Granularità

Un'attività per ogni corpo avrebbe un costo di coordinamento troppo alto rispetto al lavoro utile, soprattutto con pochi corpi. Per questo in tutte e due le versioni lavoriamo a **blocchi contigui di corpi**, tanti quanti sono i thread. Ogni corpo interagisce con tutti gli altri, quindi costa uguale agli altri, e una divisione statica in blocchi della stessa dimensione basta per bilanciare il carico.

### 1.4 Interazione con l'utente

Con la GUI ci sono due problemi in più: la simulazione non deve bloccare l'Event Dispatch Thread (EDT) di Swing, e la GUI non deve leggere i corpi mentre il motore li sta modificando. In più i comandi dell'utente (start, pausa, step, stop) vanno coordinati con il thread che fa girare la simulazione.

---

## 2. Architettura generale

Il progetto è diviso in questi package:

| Package                         | Contenuto                                                                                                                             |
| ------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------- |
| `sisco.ass02.common.n_body_seq` | versione sequenziale fornita dal prof (modello dei corpi, fisica, GUI originale)                                                      |
| `sisco.ass02.common`            | contratto comune: `SimulationEngine`, `BodyView`, `SimulationController`, `SimulationListener`, `SimulationState`, `SimulationConfig` |
| `sisco.ass02.mt`                | versione multithread: `MultiThreadedEngine`, `Worker`, `Barrier`, `BarrierImpl`                                                       |
| `sisco.ass02.exec`              | versione task-based: `ExecutorEngine`                                                                                                 |
| `sisco.ass02.gui`               | GUI: `SimulationFrame`, `BodiesPanel`, `DefaultSimulationController`, `GuiMain`                                                       |
| `sisco.ass02.bench`             | `BenchmarkMain`: misura delle prestazioni delle tre versioni                                                                          |

I due motori implementano la stessa interfaccia `SimulationEngine` (`step()`, `runSteps(m)`, `getBodies()`, `getVirtualTime()`, `shutdown()`), così benchmark e GUI li possono usare indifferentemente. Da fuori lo stato dei corpi si vede solo attraverso `BodyView`, che è in sola lettura. La fisica non l'abbiamo riscritta: tutti e due i motori usano il calcolo della forza della versione sequenziale (`NBodySimulation.computeTotalGForceOnBody`).

Tutte le versioni usano gli stessi parametri (`SimulationConfig`): `dt = 0.01`, come nello pseudo-codice del testo (abbiamo messo lo stesso valore anche in `NBodySimulation`), e seed fisso `42` per generare i corpi. In questo modo ogni versione parte dagli stessi dati e i risultati si possono confrontare direttamente.

![Diagramma delle classi](img/class-diagram.svg)

---

## 3. Versione multithread (package mt)

### 3.1 Struttura

Abbiamo usato uno schema **master-workers**, tenendo separati i componenti attivi da quelli passivi:

- **Worker** (`Worker extends Thread`, attivi): ogni worker si occupa di un blocco contiguo di corpi `[from, to)`. Li creiamo una volta sola, quando si costruisce il motore, e restano vivi per tutta la simulazione, così non paghiamo la creazione dei thread a ogni step. Non hanno metodi pubblici: parlano con il resto del sistema solo attraverso la barriera.
- **Master**: è semplicemente il thread che chiama `MultiThreadedEngine.step()`. Nei benchmark è il thread principale, nella GUI è il thread di simulazione del controller.
- **Barriera** (`Barrier` / `BarrierImpl`, passiva): è il monitor che coordina master e worker. Non usiamo nessuna classe di sincronizzazione di `java.util.concurrent`.

### 3.2 Comportamento

Master e worker (`nWorkers + 1` partecipanti in tutto) passano dalla stessa barriera tre volte per step:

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

- **START**: i worker aspettano che il master chieda un nuovo step. Se nessuno chiama `step()`, ad esempio quando la GUI è in pausa, restano fermi nel monitor senza usare CPU.
- **MID**: è il vincolo fase 1 → fase 2. Nessun worker tocca le posizioni prima che tutti abbiano finito di calcolare le velocità.
- **END**: è il vincolo fase 2 → step successivo. Quando `step()` ritorna, tutti i corpi sono in uno stato consistente e si possono leggere con `getBodies()`.

### 3.3 Il monitor `BarrierImpl`

La barriera è **ciclica** ed è scritta come monitor Java (`synchronized`, `wait`, `notifyAll`):

```java
public synchronized void hitAndWaitAll() throws InterruptedException {
    int myLap = lap;
    nArrived++;
    if (nArrived == nParticipants) {
        nArrived = 0;
        lap++;
        notifyAll();
    } else {
        while (myLap == lap) {
            wait();
        }
    }
}
```

- L'ultimo thread che arriva azzera il contatore, passa al giro successivo (`lap++`) e sveglia tutti gli altri.
- La `wait()` è dentro un `while` perché i monitor Java seguono la disciplina **Signal-and-Continue**: chi viene svegliato deve ricontrollare la condizione quando riparte. Lo stesso ciclo copre anche gli _spurious wakeup_.
- Il contatore dei giri (`lap`) è quello che rende la barriera riusabile. Senza, un thread veloce che rientra subito per il giro dopo potrebbe confondersi con quelli che stanno ancora uscendo dal giro prima.

**Visibilità della memoria.** I campi dei corpi non sono `volatile` e non sono protetti da lock. Va bene lo stesso grazie alla relazione _happens-before_ data dal monitor: tutto quello che un thread scrive prima di entrare nella barriera è visibile agli altri dopo che ne sono usciti.

### 3.4 Terminazione

`shutdown()` interrompe i worker, che sono fermi sulla barriera START e terminano con una `InterruptedException`, e poi li aspetta con `join()`. Va chiamato dal thread che esegue gli step, quando non c'è nessuno step in corso (nella GUI lo fa il thread di simulazione quando esce dal suo ciclo). Dopo `shutdown()` il motore non si può più usare.

---

## 4. Versione task-based (package exec)

### 4.1 Struttura

`ExecutorEngine` usa un `ExecutorService` a pool fisso (`Executors.newFixedThreadPool(numThreads)`) creato una volta sola. A ogni step:

1. **fase 1**: dividiamo i corpi in `min(numThreads, N)` blocchi contigui (se la divisione non è esatta, i primi blocchi prendono un corpo in più) e per ogni blocco creiamo un task che calcola forze e velocità dei suoi corpi. I task partono con `invokeAll`, che ritorna solo quando **tutti** hanno finito, quindi il vincolo fase 1 → fase 2 è rispettato senza barriere esplicite. Poi controlliamo i `Future` restituiti, così se un task lancia un'eccezione arriva al chiamante;
2. **fase 2**: le posizioni le aggiorna direttamente il thread chiamante, che poi incrementa il tempo virtuale. Questa fase costa O(N), niente rispetto agli O(N²) della fase 1, e farla nel chiamante ci evita un secondo giro di chiamate e attesa dei task.

`shutdown()` chiama lo shutdown dell'executor, che chiude i thread del pool.

### 4.2 Scelte di progetto

L'idea di questa versione è separare il lavoro da fare (i task) da chi lo esegue (i thread del pool).

Il pool lo creiamo nel costruttore e lo teniamo per tutta la simulazione. Creare un pool nuovo a ogni step vorrebbe dire creare e distruggere thread centinaia di volte, che è proprio il costo che vogliamo evitare. Così a ogni step nascono solo i task, che sono semplici `Callable` con dentro un intervallo `[from, to)`.

Per la granularità abbiamo fatto lo stesso ragionamento della versione multithread: un task per blocco e non uno per corpo. Con un task per corpo, con 5000 corpi l'executor dovrebbe mettere in coda e prendere dalla coda 5000 task a ogni step, e questo costo si aggiungerebbe al calcolo vero. Visto che ogni corpo costa uguale, con un blocco per thread il carico è già bilanciato e non guadagneremmo niente a spezzarlo di più.

La sincronizzazione sta tutta in `invokeAll`. Il thread che chiama `step()` resta bloccato finché tutti i task della fase 1 non sono finiti, quindi fa lo stesso lavoro della barriera MID della versione multithread. Le barriere START ed END qui non servono: `step()` è una normale chiamata di metodo, il chiamante manda i task di uno step solo dopo aver finito lo step precedente, e quando `step()` ritorna le posizioni sono già aggiornate.

Dopo `invokeAll` chiamiamo `get()` su ogni `Future` (`checkErrors`). I task a quel punto sono già finiti, quindi `get()` non aspetta. Serve perché se un task lancia un'eccezione l'executor la tiene dentro il `Future`: senza questo controllo l'errore passerebbe in silenzio e la simulazione andrebbe avanti con velocità sbagliate. Così invece l'eccezione arriva a chi ha chiamato `step()`.

Sulla visibilità della memoria non dobbiamo fare niente, perché ci pensa l'Executor Framework con le sue garanzie _happens-before_: quello che si fa prima di sottomettere un task è visibile al task, e quello che fa il task è visibile a chi riceve il risultato dal suo `Future`. Quindi i task vedono le posizioni aggiornate nello step prima, e il chiamante vede le velocità calcolate dai task.

### 4.3 Differenze con la versione multithread

La decomposizione è la stessa (blocchi di corpi, due fasi per step), cambia il modo in cui è scritta la coordinazione. Nella versione multithread i worker sono thread che vivono per tutta la simulazione e si sincronizzano su una barriera; in più dobbiamo gestire anche la terminazione, con `interrupt()` e `join()`. Nella versione task-based tutto questo lo fa l'executor. In cambio a ogni step si creano dei task nuovi e si passa dalla coda dell'executor.

---

## 5. GUI (package gui)

### 5.1 Struttura

Abbiamo seguito lo schema Model-View-Controller:

- **Model**: il motore di simulazione (`SimulationEngine`), uno dei due motori concorrenti (in `GuiMain` usiamo `ExecutorEngine`);
- **View**: `SimulationFrame`, cioè la finestra con i pulsanti Start, Pause, Step e Stop (i quattro comandi richiesti: avvio, pausa, avanzamento passo-passo e arresto) e una barra con stato, numero di step e tempo virtuale, più `BodiesPanel` che disegna i corpi. La view implementa `SimulationListener` e viene avvisata alla fine di ogni step;
- **Controller**: `DefaultSimulationController`, che ha un suo thread dedicato a far girare la simulazione (`simulation-loop-thread`).

![GUI della simulazione](img/gui.png)

### 5.2 Il controller come monitor

Lo stato della simulazione (`IDLE`, `RUNNING`, `PAUSED`, `STOPPED`) e la richiesta di step singolo sono protetti da un lock. I metodi chiamati dall'EDT (`start`, `pause`, `stepOnce`, `stop`; uno `start` da `PAUSED` fa ripartire la simulazione) cambiano lo stato in mutua esclusione e svegliano il thread di simulazione con `notifyAll()`. Il thread di simulazione gira in questo ciclo:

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

- In pausa il thread di simulazione è fermo nel monitor, senza attesa attiva.
- `engine.step()` gira **fuori dal lock**, così un comando dell'utente non resta mai bloccato dietro uno step in corso.
- Lo step singolo si può chiedere da `IDLE` o da `PAUSED`: fa esattamente uno step e lascia la simulazione in `PAUSED`. In questo modo l'utente può far avanzare la simulazione a mano, un passo alla volta.
- `engine.shutdown()` lo chiama il thread di simulazione quando esce dal ciclo, mai l'EDT, così non può interrompere uno step a metà. L'unica eccezione è `stop()` da `IDLE`: lì il thread di simulazione non è mai partito, non c'è nessuno step in corso e lo shutdown si fa subito.
- `STOPPED` è uno stato finale: dopo `stop()` la simulazione non riparte, per farne una nuova si riavvia il programma.

Transizioni di stato del controller:

| Stato     | `start`                                     | `pause`    | `stepOnce`                                     | `stop`      |
| --------- | ------------------------------------------- | ---------- | ---------------------------------------------- | ----------- |
| `IDLE`    | → `RUNNING` (crea il thread di simulazione) | —          | → `PAUSED` (crea il thread ed esegue uno step) | → `STOPPED` |
| `RUNNING` | —                                           | → `PAUSED` | —                                              | → `STOPPED` |
| `PAUSED`  | → `RUNNING`                                 | —          | esegue uno step, resta `PAUSED`                | → `STOPPED` |
| `STOPPED` | —                                           | —          | —                                              | —           |

Un comando che non ha senso nello stato corrente viene ignorato e comunque la view abilita solo i pulsanti dei comandi ammessi.

### 5.3 Interazione con l'EDT

L'EDT fa solo due cose: gestisce i pulsanti (operazioni brevi sul monitor) e disegna. Per questo la GUI resta reattiva anche con tanti corpi. Alla fine di ogni step il controller fa una **copia immutabile** dello stato dei corpi (`BodySnapshot`) e la passa alla view. L'EDT legge solo la copia, quindi non può vedere stati a metà mentre il motore calcola lo step successivo.

Viene visualizzato **ogni** step, quindi la view si aggiorna con `SwingUtilities.invokeAndWait` e ridisegna il pannello con `paintImmediately`. Il thread di simulazione resta fermo finché lo step non è stato disegnato e solo dopo calcola il successivo. Con `invokeLater` e `repaint()` non sarebbe garantito: Swing raggruppa le richieste di `repaint()` vicine in un unico disegno e qualche step non si vedrebbe mai. Questa attesa non porta a deadlock, perché il controller avvisa la view fuori dal suo lock e quindi l'EDT può sempre eseguire i comandi dell'utente (soprattutto `pause` e `stop`) mentre il thread di simulazione aspetta. Il rovescio della medaglia è che con la GUI la simulazione va alla velocità del disegno, ma per questa versione va bene così: le prestazioni le valutiamo solo nella versione senza GUI.

---

## 6. Modello FSP del comportamento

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

- `BARRIER` corrisponde a `BarrierImpl`: conta gli arrivi (`p[i].arrive`) e quando arriva l'ultimo abilita `release`. `release` è un'azione **condivisa** da tutti i processi (sincronizzazione multi-party): può succedere solo quando tutti sono pronti a farla, ed è il momento in cui vengono sbloccati tutti insieme.
- `WORKER(I)` alterna le due fasi passando per le barriere START, MID ed END; `MASTER` passa le tre barriere e poi fa avanzare il tempo virtuale.

### 6.1 Proprietà

**Safety: le fasi non si mescolano.** In uno step nessun worker deve aggiornare le posizioni prima che tutti abbiano calcolato le velocità:

```
property PHASES = Q[0][0],
Q[c:0..NW][u:0..NW] = ( when (c < NW && u == 0)   w[W].computeVel -> Q[c+1][0]
                      | when (c == NW && u < NW)  w[W].updatePos  -> Q[c][u+1]
                      | when (c == NW && u == NW) w[W].computeVel -> Q[1][0] ).
```

Qui `c` conta i `computeVel` e `u` gli `updatePos` dello step corrente.

**Safety: niente deadlock.** Lo controlla direttamente la _safety check_ di LTSA.

**Liveness: la simulazione va avanti.** In ogni esecuzione infinita il tempo virtuale avanza infinite volte:

```
progress STEP = {advanceVt}
```

Il sistema che verifichiamo è `||SIM = (BARRIER || forall[i:W] WORKER(i) || MASTER || PHASES)`.

### 6.2 Risultati

Su `SIM` LTSA non trova violazioni: `PHASES` è rispettata, non ci sono deadlock e la proprietà di progresso `STEP` è soddisfatta.

![LTSA — safety check di SIM](img/ltsa-sim-safety.png)

![LTSA — progress check di SIM](img/ltsa-sim-progress.png)

---

## 7. Verifica con Java PathFinder

Il modello FSP del capitolo 6 verifica il pro,tocollo. Con JPF volevamo controllare il codice Java, con `synchronized`, `wait()` e `notifyAll()`, e vedere se in qualche ordine di esecuzione dei thread qualcosa va storto.

### 7.1 Programma verificato

JPF esegue il programma provando tutti gli ordini possibili in cui i thread possono alternarsi, quindi il numero di stati cresce molto in fretta con il numero di thread, di corpi e di step. Sulla simulazione completa non sarebbe mai finito. Per questo abbiamo scritto una versione ridotta della versione multithread, `src/jpf/sisco/jpf/TestNBodyMT.java`, che tiene la parte di concorrenza uguale e semplifica tutto il resto:

- 2 corpi, 2 worker più il master, 1 step;
- i corpi sono array di `double` (`x`, `y`, `vx`, `vy`, `m`) invece di oggetti `Body`, `P2d` e `V2d`, così JPF ha meno oggetti da tenere traccia;
- la barriera è una copia di `BarrierImpl` dentro lo stesso file, con la stessa logica (contatore degli arrivi, contatore dei giri, `wait()` dentro un `while`). L'abbiamo copiata perché JPF compila e carica solo la cartella `src/jpf`;
- worker e master passano per le stesse tre barriere START / MID / END della versione completa;
- i worker fanno un numero fisso di step e poi finiscono, invece di aspettare l'interruzione: così il programma termina da solo e il master può fare `join()`.

Il `main` per prima cosa calcola lo stato finale in modo sequenziale e se lo salva. Poi reimposta i corpi, fa partire i worker, fa da master passando per le tre barriere, aspetta i worker con `join()` e confronta le posizioni con quelle sequenziali. Se anche un solo valore è diverso lancia un `AssertionError`, che JPF segnala come errore.

Configurazione (`TestNBodyMT.jpf`):

```
target = sisco.jpf.TestNBodyMT
classpath = /sisco-jpf/classes
listener = gov.nasa.jpf.listener.PreciseRaceDetector
report.console.property_violation = error,trace
```

In ogni interleaving JPF controlla tre cose:

- **deadlock**: se tutti i thread vivi restano bloccati, per esempio perché uno non viene mai svegliato dalla barriera;
- **eccezioni non gestite**: quindi anche il nostro `AssertionError`, cioè un risultato diverso da quello sequenziale;
- **data race**: con il listener `PreciseRaceDetector`, che segnala due accessi allo stesso campo da thread diversi, almeno uno in scrittura, senza sincronizzazione tra loro.

Nel nostro caso le data race sarebbero il problema più probabile: se la barriera MID non funzionasse, un worker potrebbe aggiornare `x[i]` mentre l'altro lo sta leggendo per calcolare la forza.

### 7.2 Risultati

JPF finisce con **no errors detected**: in nessuna interleaving ci sono deadlock, data race o risultati diversi da quelli sequenziali.
Stati esplorati: 10762 nuovi, 17286 visitati, 5 finali.

Questo vuol dire che, con 2 worker e il master, la barriera sincronizza davvero le due fasi e rende visibili le scritture tra i thread. Non dimostra che il programma sia corretto con qualsiasi numero di thread e di corpi, ma il protocollo è lo stesso e la versione completa cambia solo nella dimensione dei blocchi.

Per lanciarlo abbiamo usato un container Docker con JPF, montando la cartella `src/jpf` su `/sisco-jpf`:

```
javac -d classes sisco/jpf/TestNBodyMT.java
java -jar /opt/jpf/jpf-core/build/RunJPF.jar sisco/jpf/TestNBodyMT.jpf
```

---

## 8. Prestazioni

### 8.1 Come abbiamo misurato

- Macchina: Apple M4, 10 core (4 _performance_ + 6 _efficiency_), Java 17.
- Corpi generati con seed fisso, M = 50 step, N ∈ {500, 1000, 2000, 5000}.
- Thread: 1, 2, 4, 6, 8, 10, 12, 16.
- Ogni configurazione la eseguiamo una volta per scaldare la JIT e poi altre 3 volte, e prendiamo la mediana dei tempi (`System.nanoTime()`).
- Tutti i numeri vengono da `BenchmarkMain`, che nella stessa esecuzione fa girare la versione sequenziale, quella multithread e quella con Executor.
- Speedup $S = T_{seq} / T_{N}$, efficienza $E = S / N$, con N numero di thread.

### 8.2 Versione multithread

Speedup rispetto alla versione sequenziale:

| N    | T sequenziale (ms) | 1 thread | 2 thread | 4 thread | 8 thread | 10 thread | 12 thread |
| ---- | ------------------ | -------- | -------- | -------- | -------- | --------- | --------- |
| 500  | 37.9               | 1.10×    | 2.09×    | 2.53×    | 2.64×    | 2.11×     | 2.41×     |
| 1000 | 133.2              | 1.10×    | 2.09×    | 3.70×    | 3.87×    | 3.78×     | 3.99×     |
| 2000 | 538.5              | 1.06×    | 1.97×    | 3.84×    | 4.87×    | 4.86×     | 5.28×     |
| 5000 | 3498.5             | 1.09×    | 2.12×    | 4.06×    | 4.92×    | 5.22×     | 5.24×     |

### 8.3 Versione task-based

Qui il numero di thread è la dimensione del pool dell'`ExecutorEngine`.

| N    | T sequenziale (ms) | 1 thread | 2 thread | 4 thread | 8 thread | 10 thread | 12 thread |
| ---- | ------------------ | -------- | -------- | -------- | -------- | --------- | --------- |
| 500  | 37.9               | 0.82×    | 1.84×    | 2.71×    | 2.50×    | 2.23×     | 2.50×     |
| 1000 | 133.2              | 1.11×    | 2.07×    | 3.80×    | 4.61×    | 4.46×     | 4.64×     |
| 2000 | 538.5              | 1.06×    | 1.98×    | 3.76×    | 4.87×    | 4.98×     | 5.16×     |
| 5000 | 3498.5             | 1.08×    | 2.10×    | 3.87×    | 4.89×    | 5.05×     | 5.29×     |

### 8.4 Confronto

![Speedup al variare del numero di thread](img/speedup.svg)

![Efficienza al variare del numero di thread](img/efficiency.svg)

Guardando i risultati:

- con un thread solo i tempi sono quasi quelli sequenziali, quindi la coordinazione costa poco rispetto al calcolo delle forze. L'eccezione è la versione con Executor con N = 500, che è più lenta: lì il lavoro per step è poco e creare e aspettare i task a ogni step si sente;
- fino a 4 thread lo speedup è quasi lineare (efficienza intorno a 0.95 con N ≥ 1000), che torna con i 4 core _performance_ del processore;
- sopra i 4 thread entrano in gioco anche i core _efficiency_, che sono più lenti. Lo speedup cresce ancora ma meno, e l'efficienza scende. Il massimo che otteniamo è circa 5.3× con 12 thread e N ≥ 2000;
- andare oltre il numero di core (10) non porta miglioramenti significativi;
- con N piccolo (500) c'è poco lavoro per step e la sincronizzazione pesa di più: lo speedup si ferma intorno a 2.5–2.9× già con 4–6 thread;
- le due versioni concorrenti hanno lo stesso andamento e con N ≥ 2000 vanno praticamente uguali, con differenze dello stesso ordine della variabilità tra un'esecuzione e l'altra. Quindi a limitare le prestazioni è l'architettura del processore, non il meccanismo di coordinazione (barriera o `invokeAll`).

---

## 9. Conclusioni

Abbiamo realizzato due versioni concorrenti della simulazione N-Body, una multithread con platform thread e una task-based con l'Executor Framework, più una GUI che permette di controllare la simulazione e di vederne ogni step.

- **Correttezza.** Analizzando le dipendenze abbiamo trovato due vincoli di sincronizzazione per step (fase 1 → fase 2 e fase 2 → step successivo). Nella versione multithread li realizza una barriera ciclica scritta da noi, attraversata tre volte per step; in quella task-based li realizza `invokeAll`. Il modello FSP verificato con LTSA mostra che il protocollo tiene separate le fasi, non va in deadlock e fa sempre avanzare la simulazione. JPF, sulla versione semplificata, non trova deadlock, data race né risultati diversi da quelli sequenziali.
- **Prestazioni.** Tutte e due le versioni vanno meglio di quella sequenziale, con speedup quasi lineare fino a 4 thread e un massimo di circa 5.3× sulla nostra macchina. A limitare la scalabilità sono l'architettura eterogenea del processore (4 core _performance_ e 6 _efficiency_) e, con pochi corpi, il costo della sincronizzazione rispetto al lavoro di ogni step. Per N grande le due versioni si equivalgono.
- **Multithread o task-based.** Con la versione multithread bisogna gestire a mano ciclo di vita dei thread, sincronizzazione e terminazione, però i worker restano vivi per tutta la simulazione. La versione task-based lascia tutto questo all'executor ed è più semplice da scrivere, al costo di creare nuovi task a ogni step, cosa che si nota solo quando il lavoro per step è poco.
- **GUI.** Tenere separati EDT e thread di simulazione, fare il controller come monitor e passare alla view una copia dello stato ci permette di mostrare ogni step senza che la GUI smetta di rispondere ai comandi.
