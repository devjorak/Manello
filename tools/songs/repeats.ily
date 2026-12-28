% Plays a score with its repeats, for scores that don't do it themselves. Where only-last is defined first, everything is
% played once, with the last endings. Include it before notation.ily.
#(define (last-endings m)
   (music-map (lambda (x)
     (if (and (music-is-of-type? x 'volta-repeated-music) (pair? (ly:music-property x 'elements)))
         (make-sequential-music (list (ly:music-property x 'element) (last (ly:music-property x 'elements))))
         (if (music-is-of-type? x 'volta-repeated-music) (ly:music-property x 'element) x))) m))
% Music remembers how long it was before.
#(define (fresh m) (music-map (lambda (x) (let ((l (ly:music-property x 'length #f)))
     (if (and l (ly:music-property x 'length-callback #f)) (set! (ly:music-property x 'length) '())) x)) m))
#(define plain-score-handler toplevel-score-handler)
#(define (toplevel-score-handler score)
   (let* ((m (ly:score-music score))
          (new (ly:make-score (fresh (if (defined? 'only-last) (last-endings m) (unfold-repeats-fully m))))))
     (for-each (lambda (d) (ly:score-add-output-def! new d)) (reverse (ly:score-output-defs score)))
     (plain-score-handler new)))
