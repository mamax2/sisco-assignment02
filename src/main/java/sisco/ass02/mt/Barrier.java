package sisco.ass02.mt;

/**
 * chi chiama hitAndWaitAll() si blocca finché non sono arrivati tutti i partecipanti.
 */
public interface Barrier {

	void hitAndWaitAll() throws InterruptedException;

}
