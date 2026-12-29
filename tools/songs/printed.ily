% Writes down the words and loudness that a score prints. Many scores leave them out of their MIDI part.
% lilypond -dno-print-pages -dbackend=null -dinclude-settings=printed.ily SCORE.ly   makes printed.tsv
#(define pr-port (open-output-file "printed.tsv"))
#(set-port-encoding! pr-port "UTF-8")
#(define pr-ids '())
#(define (pr-id c) (if (not c) -1 (let ((m (assq c pr-ids))) (if m (cdr m)
   (let ((n (length pr-ids))) (set! pr-ids (cons (cons c n) pr-ids)) n)))))
#(define (pr-num m) (exact->inexact m))
#(define (pr-words t) (if (markup? t) (string-join (string-tokenize (markup->string t)) " ") "?"))
#(define (pr-line kind context rest)
   (let ((m (ly:context-current-moment context)))
     (format pr-port "~a\t~a\t~a\t~a\t~a\t~a\t~a\n" kind (pr-id (ly:context-find context 'Score)) (pr-id (ly:context-find context 'Staff)) (pr-id context)
        (pr-num (ly:moment-main m)) (pr-num (ly:moment-grace m)) rest)))
#(define (pr-text e) (let ((t (ly:event-property e 'text #f))) (if (string? t) t (if (markup? t) (pr-words t) "?"))))
#(define (PrintDump context)
   (make-engraver
    (listeners
     ((note-event e v) (let ((q (ly:event-property v 'pitch #f))) (if q (pr-line "N" context (+ 60 (ly:pitch-semitones q))))))
     ((text-script-event e v) (pr-line "TEXT" context (pr-text v)))
     ((text-span-event e v) (pr-line "SPAN" context (format #f "~a ~a" (ly:event-property v 'span-direction)
        (let ((d (ly:context-grob-definition context 'TextSpanner)))
          (let* ((b (ly:assoc-get 'bound-details d '())) (l (ly:assoc-get 'left b '())) (t (ly:assoc-get 'text l #f))) (if t (pr-words t) ""))))))
     ((absolute-dynamic-event e v) (pr-line "DYN" context (pr-text v)))
     ((crescendo-event e v) (pr-line "LOUDER" context (ly:event-property v 'span-direction)))
     ((decrescendo-event e v) (pr-line "SOFTER" context (ly:event-property v 'span-direction))))))
#(define (PrintBars context) (let ((last #f)) (make-engraver (listeners
     ((tempo-change-event e v) (let ((t (ly:event-property v 'text #f)) (c (ly:event-property v 'metronome-count #f)) (u (ly:event-property v 'tempo-unit #f)))
        (pr-line "TEMPO" context (format #f "~a|~a|~a" (if (and c u) c "") (if (and c u (ly:duration? u)) (pr-num (ly:moment-main (ly:duration-length u))) "") (if t (pr-words t) ""))))))
    ((process-music e)
      (let* ((now (ly:moment-main (ly:context-current-moment context)))
             (start (- now (ly:moment-main (ly:context-property context 'measurePosition ZERO-MOMENT)))))
        (if (and (ly:context-property context 'timing #t) (not (equal? start last))) (begin (set! last start) (pr-line "BAR" context (pr-num start))))))
    ((finalize e) (force-output pr-port)))))
\layout { \context { \Score \consists #PrintBars } \context { \Voice \consists #PrintDump } \context { \Dynamics \consists #PrintDump } }
