# Auditoria do OCR no Galaxy S24 Plus

Referência de produção experimental: commit 43c0bad. O módulo lab usa o mesmo RouteParser, filtro de modalidade, geometria e recorte de célula. O braço A reproduz as decisões do ExperimentalImagePipeline com observação adicional da conclusão da Task. Ambos os braços têm esse custo de observação.

## Caminho medido

O watcher de MediaStore detecta um arquivo, reserva o ID e chama readMediaOriginal. Alturas 1–99 seguem para ultrafinas, alturas a partir de 100 entram no detector de tabela. Só o caminho FULL chama o pipeline experimental. FULL decodifica e filtra antes de iniciar o motor. Ao rejeitar, o serviço chama seu OCR de imagem completa e pode reforçar a imagem. Também força a confirmação original para uma proposta Rosário/B03. A medição fornecida é de uma aceitação direta.

| Medição de uma ocorrência | ms decorridos | Interpretação |
|---|---:|---|
| MediaStore até rota | 301 | 48 ms fora do intervalo do motor, incluindo trabalho antes ou depois dele |
| Motor | 253 | Uma geometria e duas Tasks em série |
| Geometria | 12 | Inclui alocar IntArray, copiar pixels e encontrar divisórias |
| OCR | 222 | Soma até o início dos listeners, incluindo InputImage, chamada, fila e entrega |
| Restante do motor | 19 | Resíduo por diferença, não um perfil de alocação ou parser |
| Rota até clique | 57 | Fluxo de interface |
| Clique até confirmação | 145 | Espera pós-clique |
| Total | 503 | Meta de 100 ms equivale a 403 ms para esta ocorrência |

O serviço conserva um TextRecognizer latino embarcado e possui aquecimento V84. O executor de geometria é único e compartilhado. O primeiro process() parte desse executor. Os listeners padrão retornam à thread principal, onde são construídos a representação de linhas e palavras, o recorte pequeno, a ampliação e o bitmap branco da gaiola. O segundo listener valida código, caixas e tinta residual, libera os bitmaps e publica mais um callback no Handler principal. O relógio anterior não observa a fila do executor, o preparo da gaiola e a entrega separadamente. A API pública não mede tempo puro de inferência, uso de NPU ou contenção interna. Sem perfil físico não há evidência para trocar de backend. Ver [ML Kit Android](https://developers.google.com/ml-kit/vision/text-recognition/v2/android) e [Task listeners](https://developers.google.com/android/guides/tasks).

## Hipóteses por ordem de investigação

1. Um único process() com as duas colunas em um bitmap branco. Preserva altura e coordenadas, descarta as demais colunas. A redução de chamadas é verificável. O reconhecimento de gaiolas pequenas sem ampliação individual e linhas que atravessam as colunas podem aumentar rejeições. O braço B repete A no mesmo bitmap se não obtiver prova.
2. Duas chamadas simultâneas para colunas inteiras. A gaiola vencedora só é conhecida após ler os bairros. Antecipar uma coluna inteira aumenta pixels e altera escala. Operações precisam de entradas independentes, vida útil até ambas terminarem, junção pela mesma linha e medida de contenção/temperatura. Duas instâncias não garantem execução física simultânea.
3. Manter o OCR de bairros e substituir o segundo reconhecimento por um leitor restrito a letra e dois dígitos. Exigiria amostras de fontes, escala e compressão, testes de falsos positivos e rejeição de símbolos confundíveis. O custo máximo removível desse caminho depende do tempo real de gaiola. Num CSV anterior, V85.24 B no S24 apresentou mediana de 47,92 ms para a gaiola nas 100 execuções com gaiola igual ao gabarito.

A reutilização de buffers e a composição direta de escala/margem reduziriam alocações e pressão de GC. A ocorrência observada só reserva 31 ms no motor fora dos intervalos das Tasks. Essa é uma investigação secundária. O bitmap de entrada deve permanecer vivo até a última Task e o eventual fallback terminarem.

## Protocolo no aparelho

1. Selecione as mesmas dez imagens em ambos os braços. Confira os nomes, modalidades e ordem das prioridades. Confirme visualmente Eurico/C14, sem gabarito no CSV anterior, e as três imagens negativas. Para outro conjunto de prioridades, revise o gabarito antes de começar.
2. O laboratório decodifica e filtra novamente por execução. Para cada imagem executa um par de aquecimento e 20 pares medidos com alternância da ordem por imagem e repetição. Use as mesmas condições de energia, temperatura e aplicativo em primeiro plano. Exporte o relatório antes do próximo lote.
3. Leia os tempos em relógio monotônico. Task inclui o trabalho interno do SDK até a notificação observável. Delivery mede a diferença até o listener principal. Submit é parte de Task. Fallback inclui a repetição completa de A. Os intervalos sobrepostos não devem ser somados. O relatório de cada execução identifica a thread que registrou cada intervalo. O relatório final e os dados brutos ficam no aparelho.
4. Conte rota errada, abstenção, negativo correto e fallback por imagem. Calcule a mediana da diferença A−B e o p95 de cada braço apenas nos pares em que ambos fecharam a rota correta. Rejeições entram na precisão. Confira também as imagens difíceis individualmente. As execuções repetidas não substituem diversidade de imagens.
5. Avance para ensaio no grupo somente após ausência de rotas erradas/regressões, diferença mediana de pelo menos 100 ms e p95 sem piora nos pares corretos. Repita outro lote. O aplicativo offline mede decode até resultado do motor experimental. O fallback de B é o motor A. A recuperação V85.1, os outros caminhos do serviço, a entrega do WhatsApp, o clique e a confirmação exigem uma segunda comparação física no fluxo real. A meta final é reduzir a mediana de MediaStore até confirmação em pelo menos 100 ms.
