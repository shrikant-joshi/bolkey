package me.itishri.bolkey

/**
 * Real English words the AOSP list leaves out (swearing, sex and body words). Bolkey knows them, so
 * autocorrect and the red underline leave them alone, but it never suggests or autocorrects to them.
 */
object QuietWords {
    /** Also everyday Hindi words in Roman letters (cow, drink), so the Hinglish pack may suggest them. */
    private val HINDI_TOO = setOf("gay", "pee")

    private val WORDS: Set<String> = """
        anal anus arousal aroused arse arsed arsehole arseholes ass assed asses asshole assholes badass
        bastard bastards bellend bitch bitched bitches bitching bitchy bollocks boob boobs bugger buggered
        buggering buggers bullshit bullshitter bullshitting butt butthole buttholes butts clitoris
        clusterfuck cock cocks condom condoms crappier crappiest crappy cum cunt cunts dammit damn damned
        damning damnit damns dick dickhead dickheads dicks dipshit douche douchebag dumbass ejaculate
        ejaculation erection erections erotic fart farted farting farts farty fuck fucked fucker fuckers
        fuckin fucking fucks fuckup fuckups gay genital genitals gobshite goddammit goddamn goddamned hooker
        hookers hookup horny horseshit jackass masturbate masturbation motherfucker motherfuckers
        motherfucking naked nipple nipples nude nudes nudity orgasm panties panty pee peed peeing pees penis
        piss pissed pisser pisses pissing pissy poop pooped pooping poops porn porno prick pricks prostitute
        prostitutes prostitution pubic pussies pussy rape raped rapes raping rapist rapists rectum screw
        screwed screwing scrotum semen sex sexier sexiest sexual sexuality sexually sexy shit shite shithole
        shits shitshow shitted shitting shitty slut sluts smartass sperm stripper strippers suck sucking
        sucks testicle testicles tits titties tosser tossers turd turds twat twats unfuck vagina vaginal
        vulva wank wanked wanker wankers wanking whore whores wtf
    """.trim().split(Regex("\\s+")).toHashSet()

    /** [k] is a word as [Suggest.fold] gives it (lower case). */
    operator fun contains(k: String) = k in WORDS

    /** The Hinglish pack has a few of these from English text: they are not suggested from there either. */
    fun hiddenInHinglish(k: String) = k in WORDS && k !in HINDI_TOO
}
