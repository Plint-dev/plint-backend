-- 원문에서 문장을 골라 올린 이슈의 제안 문장 ("이렇게 바꾸자", #28). 원래 문장은 quote_text
ALTER TABLE issues ADD COLUMN quote_proposed_text TEXT;
